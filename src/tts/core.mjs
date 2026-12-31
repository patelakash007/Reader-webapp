export const STATE_IDLE = 'idle';
export const STATE_PLAYING = 'playing';
export const STATE_PAUSED = 'paused';
const CHUNK_TARGET = 190;
export const WORDS_PER_MIN = 180;
export const BOUNDARY_FALLBACK_MS = 100;
export const VOICE_POLL_MS = 250;
export const VOICE_POLL_TIMEOUT = 5000;
export const KEEP_ALIVE_MS = 10000;
export const PAGEHIDE_CANCEL_TIMEOUT = 15000;
export const SPEED_STEPS = [0.8, 1.0, 1.2, 1.5, 1.8, 2.0];

export function chunkText(text, baseOffset = 0, targetLen = CHUNK_TARGET) {
  const out = [];
  const len = text.length;
  let start = 0;
  while (start < len) {
    if (len - start <= targetLen) {
      out.push({ text: text.slice(start), start: baseOffset + start, end: baseOffset + len });
      break;
    }
    const end = start + targetLen;
    let splitAt = -1;

    for (let i = Math.min(end, len - 1); i >= Math.max(start + 80, start); i -= 1) {
      if (/[.!?]/.test(text[i]) && (i + 1 === len || /\s/.test(text[i + 1]))) {
        splitAt = i + 1;
        break;
      }
    }
    if (splitAt === -1) {
      for (let i = Math.min(end, len - 1); i >= Math.max(start + 80, start); i -= 1) {
        if (/[,;:]/.test(text[i]) && (i + 1 === len || /\s/.test(text[i + 1]))) {
          splitAt = i + 1;
          break;
        }
      }
    }
    if (splitAt === -1) {
      for (let i = Math.min(end, len - 1); i > start; i -= 1) {
        if (/\s/.test(text[i])) {
          splitAt = i;
          break;
        }
      }
    }

    if (splitAt === -1) splitAt = end;
    out.push({ text: text.slice(start, splitAt), start: baseOffset + start, end: baseOffset + splitAt });
    start = splitAt;
    while (start < len && /\s/.test(text[start])) start += 1;
  }
  return out;
}

export function deduplicateAndSortVoices(list) {
  const seen = new Set();
  const unique = [];
  list.forEach(voice => {
    const key = `${voice.name}\0${voice.lang}`;
    if (!seen.has(key)) {
      seen.add(key);
      unique.push(voice);
    }
  });
  return unique.sort((a, b) => {
    if (a.default !== b.default) return a.default ? -1 : 1;
    const languageA = a.lang || '';
    const languageB = b.lang || '';
    if (languageA !== languageB) return languageA.localeCompare(languageB);
    return a.name.localeCompare(b.name);
  });
}

export function resolveVoiceIndex(voices, previousSelection, userLanguage = 'en-US') {
  let selectedIndex = -1;
  if (previousSelection) {
    selectedIndex = voices.findIndex((voice, index) => (
      voice.voiceURI === previousSelection ||
      String(index) === previousSelection
    ));
  }
  if (selectedIndex === -1) selectedIndex = voices.findIndex(voice => voice.lang === userLanguage);
  if (selectedIndex === -1) {
    const languageFamily = userLanguage.split('-')[0];
    selectedIndex = voices.findIndex(voice => voice.lang && voice.lang.split('-')[0] === languageFamily);
  }
  if (selectedIndex === -1) selectedIndex = voices.findIndex(voice => voice.default);
  if (selectedIndex === -1) selectedIndex = voices.length ? 0 : -1;
  return selectedIndex;
}

function isPrecededByBr(textNode, block) {
  let cur = textNode;
  while (cur && cur !== block) {
    let prev = cur.previousSibling;
    while (prev && prev.nodeType === 3 && (!prev.nodeValue || !prev.nodeValue.trim())) {
      prev = prev.previousSibling;
    }
    if (prev) {
      return prev.nodeType === 1 && String(prev.tagName || '').toLowerCase() === 'br';
    }
    cur = cur.parentNode;
  }
  return false;
}

export function tokenizeReaderDOM(containerElement, documentObject = document) {
  const wordSpans = [];
  const wordMeta = [];
  if (!containerElement) return { spans: wordSpans, meta: wordMeta, text: '' };

  const filterShowText = typeof NodeFilter !== 'undefined' ? NodeFilter.SHOW_TEXT : 4;
  const filterAccept = typeof NodeFilter !== 'undefined' ? NodeFilter.FILTER_ACCEPT : 1;
  const filterReject = typeof NodeFilter !== 'undefined' ? NodeFilter.FILTER_REJECT : 2;
  const filterSkip = typeof NodeFilter !== 'undefined' ? NodeFilter.FILTER_SKIP : 3;

  const walker = documentObject.createTreeWalker(containerElement, filterShowText, {
    acceptNode(node) {
      if (!node.nodeValue) return filterSkip;
      const parent = node.parentElement;
      if (!parent) return filterSkip;
      const tag = parent.tagName.toLowerCase();
      if (tag === 'script' || tag === 'style') return filterReject;
      return filterAccept;
    }
  });
  const textNodes = [];
  while (walker.nextNode()) textNodes.push(walker.currentNode);

  const wordPattern = /\S+/g;
  let lastBlockElement = null;
  const textParts = [];
  let currentLen = 0;
  let trailingWhitespace = false;
  let trailingNewlines = 0;

  textNodes.forEach(textNode => {
    const text = textNode.nodeValue;
    const parentBlock = textNode.parentElement
      ? textNode.parentElement.closest('p, h1, h2, h3, h4, h5, h6, li, blockquote, pre, td, th, table')
      : null;

    // A whitespace-only text node between inline elements is meaningful.
    // Keep it in the spoken text without disturbing the DOM or block tracking.
    if (!text.trim()) {
      textParts.push(text);
      currentLen += text.length;
      trailingWhitespace = true;
      trailingNewlines = text.endsWith('\n\n') ? 2 : (text.endsWith('\n') ? 1 : 0);
      return;
    }

    if (parentBlock && lastBlockElement && parentBlock !== lastBlockElement) {
      if (trailingNewlines < 2) {
        const needed = 2 - trailingNewlines;
        const nls = '\n'.repeat(needed);
        textParts.push(nls);
        currentLen += needed;
        trailingNewlines = 2;
        trailingWhitespace = true;
      }
    } else if (currentLen > 0 && !trailingWhitespace && isPrecededByBr(textNode, parentBlock)) {
      textParts.push('\n');
      currentLen += 1;
      trailingWhitespace = true;
      trailingNewlines = 1;
    }
    lastBlockElement = parentBlock;

    const fragment = documentObject.createDocumentFragment();
    let lastIndex = 0;
    let match;
    wordPattern.lastIndex = 0;
    while ((match = wordPattern.exec(text)) !== null) {
      if (match.index > lastIndex) {
        const whitespace = text.slice(lastIndex, match.index);
        if (typeof documentObject.createTextNode === 'function') {
          fragment.appendChild(documentObject.createTextNode(whitespace));
        }
        textParts.push(whitespace);
        currentLen += whitespace.length;
        trailingWhitespace = /\s$/.test(whitespace);
        trailingNewlines = whitespace.endsWith('\n\n') ? 2 : (whitespace.endsWith('\n') ? 1 : 0);
      }
      const wordText = match[0];
      const span = documentObject.createElement('span');
      span.className = 'tts-word';
      const wordIndex = wordMeta.length;
      span.setAttribute('data-word-idx', String(wordIndex));
      span.textContent = wordText;
      fragment.appendChild(span);

      const wordStart = currentLen;
      textParts.push(wordText);
      currentLen += wordText.length;
      const wordEnd = currentLen;
      wordSpans.push(span);
      wordMeta.push({ index: wordIndex, text: wordText, start: wordStart, end: wordEnd, element: span });
      lastIndex = match.index + wordText.length;
      trailingWhitespace = false;
      trailingNewlines = 0;
    }
    if (lastIndex < text.length) {
      const trailing = text.slice(lastIndex);
      if (typeof documentObject.createTextNode === 'function') {
        fragment.appendChild(documentObject.createTextNode(trailing));
      }
      textParts.push(trailing);
      currentLen += trailing.length;
      trailingWhitespace = /\s$/.test(trailing);
      trailingNewlines = trailing.endsWith('\n\n') ? 2 : (trailing.endsWith('\n') ? 1 : 0);
    }
    if (textNode.parentNode) textNode.parentNode.replaceChild(fragment, textNode);
  });

  return { spans: wordSpans, meta: wordMeta, text: textParts.join('') };
}
