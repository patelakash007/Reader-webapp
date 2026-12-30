import { decodeTextBuffer, enforceExtractedTextLimit, getExtension } from './parser.mjs';

export const SUPPORTED_FILE_EXTENSIONS = new Set(['md', 'markdown', 'txt', 'html', 'htm']);
export const MAX_RAW_FILE_BYTES = 10 * 1024 * 1024;

const SUPPORTED_MIME_PREFIXES = ['text/plain', 'text/markdown', 'text/x-markdown', 'text/html'];
const SHARE_QUERY_KEYS = ['share_title', 'share_text', 'share_url'];
const STRIP_HTML_SELECTORS = 'script, style, noscript, template, svg, iframe, object, embed, nav, header, footer, aside, form, button';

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
  if (text) {
    parts.push(text);
  }
  if (url && (!text || !text.includes(url))) {
    parts.push(url);
  }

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

function collapseInlineWhitespace(text) {
  return String(text || '').replace(/\s+/g, ' ');
}

function sanitizeSafeHtmlHref(rawHref) {
  const href = String(rawHref || '').trim();
  if (!href) return '';
  if (/^(https?:|mailto:)/i.test(href)) return href;
  return '';
}

function convertDomNodeToMarkdown(node, listDepth = 0) {
  if (!node) return '';
  if (node.nodeType === 3) {
    return collapseInlineWhitespace(node.nodeValue || '');
  }
  if (node.nodeType !== 1) return '';

  const tag = String(node.tagName || '').toLowerCase();
  if (tag === 'br') return '\n';
  if (tag === 'hr') return '\n\n---\n\n';
  if (tag === 'img') {
    const alt = collapseInlineWhitespace(node.getAttribute ? node.getAttribute('alt') || '' : '').trim();
    return alt ? `[Image: ${alt}]` : '';
  }
  if (tag === 'pre') {
    const codeText = (node.textContent || '').replace(/\r\n?/g, '\n').replace(/^\n+|\n+$/g, '');
    return codeText ? `\n\n\`\`\`\n${codeText}\n\`\`\`\n\n` : '';
  }
  if (tag === 'code') {
    const inlineCode = (node.textContent || '').replace(/\r\n?/g, ' ').trim();
    return inlineCode ? `\`${inlineCode}\`` : '';
  }

  const childrenText = Array.from(node.childNodes || [])
    .map(child => convertDomNodeToMarkdown(child, tag === 'ul' || tag === 'ol' ? listDepth + 1 : listDepth))
    .join('');

  if (/^h[1-6]$/.test(tag)) {
    const level = Number(tag.charAt(1));
    const headingText = childrenText.trim();
    return headingText ? `\n\n${'#'.repeat(level)} ${headingText}\n\n` : '';
  }
  if (tag === 'p') {
    const para = childrenText.trim();
    return para ? `\n\n${para}\n\n` : '';
  }
  if (tag === 'strong' || tag === 'b') {
    const inner = childrenText.trim();
    return inner ? `**${inner}**` : '';
  }
  if (tag === 'em' || tag === 'i') {
    const inner = childrenText.trim();
    return inner ? `*${inner}*` : '';
  }
  if (tag === 'a') {
    const label = childrenText.trim();
    const href = sanitizeSafeHtmlHref(node.getAttribute ? node.getAttribute('href') : '');
    if (!label) return href || '';
    return href ? `[${label}](${href})` : label;
  }
  if (tag === 'blockquote') {
    const quote = childrenText.trim();
    if (!quote) return '';
    const lines = quote.split('\n').map(line => `> ${line}`).join('\n');
    return `\n\n${lines}\n\n`;
  }
  if (tag === 'ul' || tag === 'ol') {
    const items = Array.from(node.children || []).filter(child => String(child.tagName || '').toLowerCase() === 'li');
    const indent = '  '.repeat(Math.max(0, listDepth));
    const rendered = items.map((item, idx) => {
      const marker = tag === 'ol' ? `${idx + 1}. ` : '- ';
      const itemBody = Array.from(item.childNodes || [])
        .map(child => convertDomNodeToMarkdown(child, listDepth + 1))
        .join('')
        .trim()
        .replace(/\n{2,}/g, '\n');
      return itemBody ? `${indent}${marker}${itemBody}` : '';
    }).filter(Boolean);
    return rendered.length ? `\n\n${rendered.join('\n')}\n\n` : '';
  }
  if (tag === 'div' || tag === 'section' || tag === 'article' || tag === 'main' || tag === 'tr') {
    const block = childrenText.trim();
    return block ? `\n\n${block}\n\n` : '';
  }
  if (tag === 'td' || tag === 'th') {
    const cell = childrenText.trim();
    return cell ? `${cell} ` : '';
  }

  return childrenText;
}

export function extractReadableFromHtml(htmlString) {
  const raw = String(htmlString || '');
  if (!raw.trim()) return '';

  if (typeof DOMParser !== 'undefined') {
    const parser = new DOMParser();
    const doc = parser.parseFromString(raw, 'text/html');
    const title = (doc.title || '').trim();
    const body = doc.body;
    if (!body) return title;

    body.querySelectorAll(STRIP_HTML_SELECTORS).forEach(el => el.remove());

    const articleCandidate = body.querySelector('article, main');
    const root = articleCandidate && (articleCandidate.textContent || '').trim().length >= 200
      ? articleCandidate
      : body;

    let markdown = convertDomNodeToMarkdown(root)
      .replace(/[ \t]+\n/g, '\n')
      .replace(/\n{3,}/g, '\n\n')
      .trim();

    if (title) {
      const firstLine = markdown.split('\n')[0].replace(/^#+\s*/, '').trim();
      if (!firstLine || firstLine.toLowerCase() !== title.toLowerCase()) {
        markdown = markdown ? `# ${title}\n\n${markdown}` : `# ${title}`;
      }
    }
    return markdown;
  }

  // Fallback for non-DOM environments (e.g. Node unit tests)
  const titleMatch = raw.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  const title = titleMatch ? collapseInlineWhitespace(titleMatch[1]).trim() : '';
  const stripped = raw
    .replace(/<(script|style|noscript|template|svg|iframe|nav|header|footer|aside|form)[^>]*>[\s\S]*?<\/\1>/gi, ' ')
    .replace(/<h([1-6])[^>]*>([\s\S]*?)<\/h\1>/gi, (_m, lvl, inner) => `\n\n${'#'.repeat(Number(lvl))} ${collapseInlineWhitespace(inner).trim()}\n\n`)
    .replace(/<li[^>]*>([\s\S]*?)<\/li>/gi, (_m, inner) => `\n- ${collapseInlineWhitespace(inner).trim()}`)
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<\/(p|div|section|article|blockquote|tr)>/gi, '\n\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;/gi, "'")
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();

  if (title && !stripped.toLowerCase().includes(title.toLowerCase())) {
    return stripped ? `# ${title}\n\n${stripped}` : `# ${title}`;
  }
  return stripped;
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
    name: file.name || 'document',
    kind: htmlMode ? 'html' : 'text'
  };
}

export function createPwaController(context, { ui, reader }) {
  const { els } = context;
  let deferredInstallPrompt = null;
  let waitingWorker = null;
  let initialized = false;
  let dragDepth = 0;

  function showUpdateBanner(worker = null) {
    if (worker) waitingWorker = worker;
    if (els.updateBanner) {
      els.updateBanner.hidden = false;
    }
  }

  function hideUpdateBanner() {
    if (els.updateBanner) {
      els.updateBanner.hidden = true;
    }
  }

  function applyPendingUpdate() {
    hideUpdateBanner();
    if (waitingWorker && typeof waitingWorker.postMessage === 'function') {
      try {
        waitingWorker.postMessage({ type: 'SKIP_WAITING' });
      } catch (_err) {
        // Reload directly if messaging fails.
      }
    }
    if (typeof window !== 'undefined' && window.location && typeof window.location.reload === 'function') {
      window.location.reload();
    }
  }

  function registerServiceWorker() {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return;

    const hadController = Boolean(navigator.serviceWorker.controller);
    let updateShown = false;

    const notifyUpdateOnce = worker => {
      if (updateShown) return;
      updateShown = true;
      showUpdateBanner(worker);
    };

    if (typeof navigator.serviceWorker.addEventListener === 'function') {
      navigator.serviceWorker.addEventListener('controllerchange', () => {
        if (hadController) {
          notifyUpdateOnce(null);
        }
      });
    }

    const trackRegistration = registration => {
      if (!registration) return;
      if (registration.waiting && hadController) {
        notifyUpdateOnce(registration.waiting);
      }
      if (typeof registration.addEventListener === 'function') {
        registration.addEventListener('updatefound', () => {
          const installing = registration.installing;
          if (!installing || typeof installing.addEventListener !== 'function') return;
          installing.addEventListener('statechange', () => {
            if (installing.state === 'installed' && navigator.serviceWorker.controller) {
              notifyUpdateOnce(registration.waiting || installing);
            }
          });
        });
      }
    };

    const register = () => {
      navigator.serviceWorker.register('./sw.js', { updateViaCache: 'none' })
        .then(trackRegistration)
        .catch(err => {
          console.warn('Service worker registration failed.', err);
        });
    };

    if (typeof document !== 'undefined' && document.readyState === 'complete') register();
    else if (typeof window !== 'undefined') window.addEventListener('load', register, { once: true });
  }

  function setInstallButtonVisible(visible) {
    if (!els.installBtn) return;
    els.installBtn.hidden = !visible;
  }

  async function triggerInstallPrompt() {
    if (!deferredInstallPrompt) return;
    const promptEvent = deferredInstallPrompt;
    deferredInstallPrompt = null;
    try {
      await promptEvent.prompt();
      const choice = await promptEvent.userChoice;
      if (choice && choice.outcome === 'accepted') {
        setInstallButtonVisible(false);
        ui.showStatus('Installing Reader...', 'success');
      } else {
        setInstallButtonVisible(false);
      }
    } catch (_err) {
      setInstallButtonVisible(false);
    }
  }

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
      ui.showStatus(err && err.message ? err.message : 'Could not open this file.', 'error');
    }
  }

  function consumeSharedLaunch() {
    if (typeof window === 'undefined' || !window.location) return false;
    const sharedText = extractSharedTextFromSearch(window.location.search);
    if (!sharedText) return false;

    try {
      const url = new URL(window.location.href);
      SHARE_QUERY_KEYS.forEach(key => url.searchParams.delete(key));
      if (window.history && typeof window.history.replaceState === 'function') {
        window.history.replaceState({}, '', url.pathname + url.search + url.hash);
      }
    } catch (_err) {
      // Ignore history errors in restricted frames.
    }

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
      if (files && files.length) {
        openLocalFile(files[0]);
      }
    });
  }

  function bindEvents() {
    if (initialized) return;
    initialized = true;

    if (els.pasteReadBtn) {
      els.pasteReadBtn.addEventListener('click', pasteAndRead);
    }

    if (els.fileInput) {
      els.fileInput.addEventListener('change', event => {
        const input = event.target;
        const file = input && input.files ? input.files[0] : null;
        if (input) input.value = '';
        if (file) openLocalFile(file);
      });
    }

    if (els.installBtn) {
      els.installBtn.addEventListener('click', triggerInstallPrompt);
    }

    if (els.updateRefreshBtn) {
      els.updateRefreshBtn.addEventListener('click', applyPendingUpdate);
    }

    if (els.updateDismissBtn) {
      els.updateDismissBtn.addEventListener('click', hideUpdateBanner);
    }

    if (typeof window !== 'undefined') {
      window.addEventListener('beforeinstallprompt', event => {
        event.preventDefault();
        deferredInstallPrompt = event;
        setInstallButtonVisible(true);
      });

      window.addEventListener('appinstalled', () => {
        deferredInstallPrompt = null;
        setInstallButtonVisible(false);
        ui.showStatus('Reader installed on your device.', 'success');
      });
    }

    bindDragAndDrop();
    bindLaunchQueue();
  }

  return {
    applyPendingUpdate,
    bindEvents,
    consumeSharedLaunch,
    hideUpdateBanner,
    openLocalFile,
    pasteAndRead,
    registerServiceWorker,
    showUpdateBanner
  };
}
