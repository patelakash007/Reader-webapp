import { formatError } from '../core/utils.mjs';
import { decodeTextBuffer, enforceExtractedTextLimit, getExtension } from '../parser/text-decode.mjs';
import { extractReadableFromHtml } from '../parser/html-import.mjs';

export const SUPPORTED_FILE_EXTENSIONS = new Set(['md', 'markdown', 'txt', 'html', 'htm']);
export const MAX_RAW_FILE_BYTES = 10 * 1024 * 1024;

const SUPPORTED_MIME_PREFIXES = ['text/plain', 'text/markdown', 'text/x-markdown', 'text/html'];
const SHARE_QUERY_KEYS = ['share_title', 'share_text', 'share_url'];

export function extractSharedTextFromSearch(search) {
  if (!search || typeof search !== 'string') return null;
  const params = new URLSearchParams(search);
  const title = (params.get('share_title') || '').trim();
  const text = (params.get('share_text') || '').trim();
  const url = (params.get('share_url') || '').trim();

  if (!title && !text && !url) return null;

  const parts = [];
  if (title && (!text || !text.toLowerCase().startsWith(title.toLowerCase()))) {
    parts.push(`# ${title}`);
  }
  if (text) parts.push(text);
  if (url && (!text || !text.includes(url))) parts.push(url);

  return parts.join('\n\n').trim() || null;
}

export function isSupportedReaderFile(file) {
  if (!file) return false;
  const ext = getExtension(file.name || '');
  if (SUPPORTED_FILE_EXTENSIONS.has(ext)) return true;
  const mime = String(file.type || '').toLowerCase().split(';')[0].trim();
  return SUPPORTED_MIME_PREFIXES.includes(mime);
}

function isHtmlFile(file) {
  const ext = getExtension(file && file.name ? file.name : '');
  if (ext === 'html' || ext === 'htm') return true;
  const mime = String((file && file.type) || '').toLowerCase().split(';')[0].trim();
  return mime === 'text/html';
}

export async function readLocalReaderFile(file) {
  if (!file) throw new Error('No file selected.');
  if (!isSupportedReaderFile(file)) {
    throw new Error('Please choose a .md, .txt, or .html file.');
  }
  if (typeof file.size === 'number' && file.size > MAX_RAW_FILE_BYTES) {
    throw new Error('File is too large for the browser reader (limit is 10 MB).');
  }

  let decoded;
  if (typeof file.arrayBuffer === 'function') {
    const buffer = await file.arrayBuffer();
    decoded = decodeTextBuffer(buffer);
  } else if (typeof file.text === 'function') {
    decoded = await file.text();
  } else {
    throw new Error('Could not read this file in your browser.');
  }

  const htmlMode = isHtmlFile(file);
  const text = htmlMode ? extractReadableFromHtml(decoded) : decoded;
  if (!text || !text.trim()) {
    throw new Error('This file does not contain readable text.');
  }

  const safeText = enforceExtractedTextLimit(text, file.name || 'file');
  return {
    text: safeText,
    name: file.name || 'document'
  };
}

export function createShareAndFiles(context, { ui, reader }) {
  const { els } = context;
  let dragDepth = 0;

  async function pasteAndRead() {
    if (typeof navigator === 'undefined' || !navigator.clipboard || typeof navigator.clipboard.readText !== 'function') {
      ui.showStatus('Paste directly into the box — clipboard shortcut is not available here.', 'info');
      if (els.pasteArea) els.pasteArea.focus();
      return;
    }

    try {
      const text = await navigator.clipboard.readText();
      if (!text || !text.trim()) {
        ui.showStatus('Clipboard is empty.', 'error');
        return;
      }
      if (els.pasteArea) els.pasteArea.value = text;
      reader.toggleClearBtn();
      reader.loadTextFlow(text);
    } catch (_err) {
      ui.showStatus('Clipboard permission denied — paste directly into the box.', 'error');
      if (els.pasteArea) els.pasteArea.focus();
    }
  }

  async function openLocalFile(file) {
    if (!file) return;
    ui.showLoader('Reading file...');
    try {
      const result = await readLocalReaderFile(file);
      ui.hideLoader();
      if (els.pasteArea) els.pasteArea.value = result.text;
      reader.toggleClearBtn();
      reader.loadTextFlow(result.text);
    } catch (err) {
      ui.hideLoader();
      ui.showStatus(formatError(err) || 'Could not open this file.', 'error');
    }
  }

  function consumeSharedLaunch() {
    if (typeof window === 'undefined' || !window.location) return false;
    const search = window.location.search || '';
    const params = new URLSearchParams(search);
    const hasShareParam = SHARE_QUERY_KEYS.some(key => params.has(key));
    if (!hasShareParam) return false;

    try {
      const url = new URL(window.location.href);
      SHARE_QUERY_KEYS.forEach(key => url.searchParams.delete(key));
      if (window.history && typeof window.history.replaceState === 'function') {
        window.history.replaceState({}, '', url.pathname + url.search + url.hash);
      }
    } catch (_err) {
      // Ignore history errors in restricted frames.
    }

    const sharedText = extractSharedTextFromSearch(search);
    if (!sharedText) return false;

    if (els.pasteArea) els.pasteArea.value = sharedText;
    reader.toggleClearBtn();
    reader.loadTextFlow(sharedText);
    return true;
  }

  function bindLaunchQueue() {
    if (typeof window === 'undefined' || !window.launchQueue || typeof window.launchQueue.setConsumer !== 'function') {
      return;
    }
    window.launchQueue.setConsumer(async launchParams => {
      if (!launchParams || !Array.isArray(launchParams.files) || !launchParams.files.length) return;
      try {
        const handle = launchParams.files[0];
        if (handle && typeof handle.getFile === 'function') {
          const file = await handle.getFile();
          await openLocalFile(file);
        }
      } catch (_err) {
        ui.showStatus('Could not open the selected file.', 'error');
      }
    });
  }

  function bindDragAndDrop() {
    if (!els.inputView) return;
    const clearDrag = () => {
      dragDepth = 0;
      els.inputView.classList.remove('drag-active');
    };

    els.inputView.addEventListener('dragenter', event => {
      if (!event.dataTransfer || !Array.from(event.dataTransfer.types || []).includes('Files')) return;
      event.preventDefault();
      dragDepth += 1;
      els.inputView.classList.add('drag-active');
    });

    els.inputView.addEventListener('dragover', event => {
      if (!event.dataTransfer || !Array.from(event.dataTransfer.types || []).includes('Files')) return;
      event.preventDefault();
      event.dataTransfer.dropEffect = 'copy';
    });

    els.inputView.addEventListener('dragleave', () => {
      dragDepth = Math.max(0, dragDepth - 1);
      if (dragDepth === 0) els.inputView.classList.remove('drag-active');
    });

    els.inputView.addEventListener('drop', event => {
      event.preventDefault();
      clearDrag();
      const files = event.dataTransfer && event.dataTransfer.files;
      if (files && files.length) openLocalFile(files[0]);
    });
  }

  function bindEvents() {
    if (els.pasteReadBtn) els.pasteReadBtn.addEventListener('click', pasteAndRead);
    if (els.fileInput) {
      els.fileInput.addEventListener('change', event => {
        const input = event.target;
        const file = input && input.files ? input.files[0] : null;
        if (input) input.value = '';
        if (file) openLocalFile(file);
      });
    }
    bindDragAndDrop();
    bindLaunchQueue();
  }

  return {
    bindEvents,
    consumeSharedLaunch,
    openLocalFile,
    pasteAndRead
  };
}
