import { CHUNK_TARGET } from './constants.mjs';

const BLOCK_TAGS = new Set([
  'P', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6',
  'LI', 'BLOCKQUOTE', 'PRE', 'TD', 'TH', 'TR', 'TABLE'
]);

const UNICODE_WS_RE = /\s/;

function isUnicodeWs(str, idx) {
  return UNICODE_WS_RE.test(str[idx]);
}

function isWsAt(str, idx) {
  const code = str.charCodeAt(idx);
  if (code === 32 || (code >= 9 && code <= 13)) return true;
  if (code < 128) return false;
  if (code === 160) return true;
  return isUnicodeWs(str, idx);
}

function hasNonWhitespace(str) {
  const len = str.length;
  for (let i = 0; i < len; i += 1) {
    const code = str.charCodeAt(i);
    if (code === 32 || (code >= 9 && code <= 13)) continue;
    if (code < 128) return true;
    if (code !== 160 && !isUnicodeWs(str, i)) return true;
  }
  return false;
}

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
    const minBreak = start + 80;
    const limit = end < len ? end : len - 1;
    let splitAt = -1;

    // Prefer sentence boundaries [.!?] within comfortable window (>= start + 80)
    for (let i = limit; i >= minBreak; i -= 1) {
      const c = text.charCodeAt(i);
      if (c === 46 || c === 33 || c === 63) {
        if (i + 1 === len) {
          splitAt = i + 1;
          break;
        }
        const n = text.charCodeAt(i + 1);
        if (n === 32 || (n >= 9 && n <= 13) || (n >= 128 && (n === 160 || isUnicodeWs(text, i + 1)))) {
          splitAt = i + 1;
          break;
        }
      }
    }

    // Next prefer clause boundaries [,;:]
    if (splitAt === -1) {
      for (let i = limit; i >= minBreak; i -= 1) {
        const c = text.charCodeAt(i);
        if (c === 44 || c === 59 || c === 58) {
          if (i + 1 === len) {
            splitAt = i + 1;
            break;
          }
          const n = text.charCodeAt(i + 1);
          if (n === 32 || (n >= 9 && n <= 13) || (n >= 128 && (n === 160 || isUnicodeWs(text, i + 1)))) {
            splitAt = i + 1;
            break;
          }
        }
      }
    }

    // Fall back to any whitespace
    if (splitAt === -1) {
      for (let i = limit; i > start; i -= 1) {
        const c = text.charCodeAt(i);
        if (c === 32 || (c >= 9 && c <= 13) || (c >= 128 && (c === 160 || isUnicodeWs(text, i)))) {
          splitAt = i;
          break;
        }
      }
    }

    if (splitAt === -1) splitAt = end;
    if (splitAt > start && splitAt < len) {
      const prevCode = text.charCodeAt(splitAt - 1);
      if (prevCode >= 0xD800 && prevCode <= 0xDBFF) {
        if (splitAt - 1 > start) splitAt -= 1;
        else splitAt += 1;
      }
    }
    out.push({ text: text.slice(start, splitAt), start: baseOffset + start, end: baseOffset + splitAt });
    start = splitAt;
    while (start < len) {
      const c = text.charCodeAt(start);
      if (c === 32 || (c >= 9 && c <= 13) || (c >= 128 && (c === 160 || isUnicodeWs(text, start)))) {
        start += 1;
      } else {
        break;
      }
    }
  }
  return out;
}

export function deduplicateAndSortVoices(list) {
  const seen = new Set();
  const unique = [];
  for (let i = 0; i < list.length; i += 1) {
    const voice = list[i];
    const key = `${voice.name}\0${voice.lang}`;
    if (!seen.has(key)) {
      seen.add(key);
      unique.push(voice);
    }
  }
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

// Single-pass linear O(n) DOM text collector.
// Eliminates O(n^2) previousSibling/textContent scans and repeated element.closest() calls.
function collectTextRuns(root) {
  const runs = [];
  let sawBr = false;

  function visit(node, currentBlock) {
    const type = node.nodeType;
    if (type === 3) {
      const value = node.nodeValue;
      if (!value) return;
      const nonWs = hasNonWhitespace(value);
      runs.push({ node, block: currentBlock, afterBr: sawBr, nonWs });
      if (nonWs) sawBr = false;
      return;
    }
    if (type !== 1 && type !== 11) return;

    let nextBlock = currentBlock;
    if (type === 1) {
      const tag = node.tagName ? node.tagName.toUpperCase() : '';
      if (tag === 'SCRIPT' || tag === 'STYLE') return;
      if (tag === 'BR') {
        sawBr = true;
        return;
      }
      if (BLOCK_TAGS.has(tag)) {
        nextBlock = node;
        sawBr = false;
      }
    }

    if ('firstChild' in node) {
      let child = node.firstChild;
      while (child) {
        visit(child, nextBlock);
        child = child.nextSibling;
      }
    } else if (Array.isArray(node.childNodes)) {
      const children = node.childNodes;
      for (let i = 0; i < children.length; i += 1) {
        visit(children[i], nextBlock);
      }
    }
  }

  visit(root, null);
  return runs;
}

function unwrapExistingWordSpans(containerElement, documentObject) {
  if (typeof containerElement.querySelectorAll !== 'function') return;
  const existingSpans = containerElement.querySelectorAll('.tts-word');
  if (!existingSpans || !existingSpans.length) return;
  const canCreateText = typeof documentObject.createTextNode === 'function';
  for (let i = 0; i < existingSpans.length; i += 1) {
    const span = existingSpans[i];
    if (span.parentNode && canCreateText) {
      span.parentNode.replaceChild(documentObject.createTextNode(span.textContent || ''), span);
    }
  }
  if (typeof containerElement.normalize === 'function') containerElement.normalize();
}

export function tokenizeReaderDOM(containerElement, documentObject = document, options = {}) {
  const wordSpans = [];
  const wordMeta = [];
  if (!containerElement) return { spans: wordSpans, meta: wordMeta, text: '' };

  if (!options.skipUnwrap) {
    unwrapExistingWordSpans(containerElement, documentObject);
  }

  const runs = collectTextRuns(containerElement);
  const startWordIndex = options.startWordIndex || 0;
  const canCreateText = typeof documentObject.createTextNode === 'function';
  const spanTemplate = documentObject.createElement('span');
  if (spanTemplate.classList && typeof spanTemplate.classList.add === 'function') {
    spanTemplate.classList.add('tts-word');
  } else {
    spanTemplate.className = 'tts-word';
  }
  const canCloneSpan = typeof spanTemplate.cloneNode === 'function';

  let lastBlockElement = null;
  const textParts = [];
  let currentLen = 0;
  let trailingWhitespace = false;
  let trailingNewlines = 0;
  let pendingBreak = '';

  for (let r = 0; r < runs.length; r += 1) {
    const run = runs[r];
    const textNode = run.node;
    const text = textNode.nodeValue;
    if (!text) continue;

    const parentBlock = run.block;
    const afterBr = run.afterBr;

    if (!run.nonWs) {
      if (currentLen > 0) {
        if (afterBr || (pendingBreak === '\n' && (text.includes('\n') || text.includes('\r')))) {
          pendingBreak = '\n';
        } else if (!pendingBreak) {
          pendingBreak = ' ';
        }
      }
      continue;
    }

    const startsWithWs = isWsAt(text, 0);

    if (parentBlock && lastBlockElement && parentBlock !== lastBlockElement) {
      if (trailingNewlines < 2) {
        const needed = 2 - trailingNewlines;
        textParts.push(needed === 2 ? '\n\n' : '\n');
        currentLen += needed;
        trailingNewlines = 2;
        trailingWhitespace = true;
      }
      pendingBreak = '';
    } else if (currentLen > 0 && (afterBr || pendingBreak === '\n')) {
      if (trailingNewlines < 1 && !startsWithWs) {
        textParts.push('\n');
        currentLen += 1;
        trailingNewlines = 1;
        trailingWhitespace = true;
      }
      pendingBreak = '';
    } else if (currentLen > 0 && pendingBreak && !trailingWhitespace && !startsWithWs) {
      textParts.push(' ');
      currentLen += 1;
      trailingWhitespace = true;
      trailingNewlines = 0;
      pendingBreak = '';
    } else {
      pendingBreak = '';
    }
    lastBlockElement = parentBlock;

    const fragment = documentObject.createDocumentFragment();
    const tLen = text.length;
    let i = 0;
    let lastIndex = 0;

    while (i < tLen) {
      while (i < tLen && isWsAt(text, i)) i += 1;
      if (i >= tLen) break;

      if (i > lastIndex) {
        const whitespace = text.slice(lastIndex, i);
        if (canCreateText) fragment.appendChild(documentObject.createTextNode(whitespace));
        textParts.push(whitespace);
        currentLen += whitespace.length;
        const lastChar = whitespace.charCodeAt(whitespace.length - 1);
        trailingWhitespace = isWsAt(whitespace, whitespace.length - 1);
        trailingNewlines = lastChar === 10
          ? (whitespace.length >= 2 && whitespace.charCodeAt(whitespace.length - 2) === 10 ? 2 : 1)
          : 0;
      }

      const wordPosStart = i;
      while (i < tLen && !isWsAt(text, i)) i += 1;
      const wordText = text.slice(wordPosStart, i);

      let span;
      if (canCloneSpan) {
        span = spanTemplate.cloneNode(false);
      } else {
        span = documentObject.createElement('span');
        if (span.classList && typeof span.classList.add === 'function') span.classList.add('tts-word');
        else span.className = 'tts-word';
      }
      const wordIndex = startWordIndex + wordMeta.length;
      span.setAttribute('data-word-idx', String(wordIndex));
      span.textContent = wordText;
      fragment.appendChild(span);

      const wordStart = currentLen;
      textParts.push(wordText);
      currentLen += wordText.length;
      const wordEnd = currentLen;
      wordSpans.push(span);
      wordMeta.push({ index: wordIndex, text: wordText, start: wordStart, end: wordEnd, element: span });
      lastIndex = i;
      trailingWhitespace = false;
      trailingNewlines = 0;
    }

    if (lastIndex < tLen) {
      const trailing = text.slice(lastIndex);
      if (canCreateText) fragment.appendChild(documentObject.createTextNode(trailing));
      textParts.push(trailing);
      currentLen += trailing.length;
      const lastChar = trailing.charCodeAt(trailing.length - 1);
      trailingWhitespace = isWsAt(trailing, trailing.length - 1);
      trailingNewlines = lastChar === 10
        ? (trailing.length >= 2 && trailing.charCodeAt(trailing.length - 2) === 10 ? 2 : 1)
        : 0;
    }

    if (textNode.parentNode) textNode.parentNode.replaceChild(fragment, textNode);
  }

  return { spans: wordSpans, meta: wordMeta, text: textParts.join('') };
}

// Incremental on-demand indexer for large multi-chunk documents (.reader-chunk wrappers).
// Indexes and tokenizes ONLY the active chunk(s) (~6KB = ~500 words -> ~2ms) instead of walking
// tens of thousands of off-screen DOM nodes up front.
export function createLazyChunkIndexer(containerElement) {
  if (!containerElement || !containerElement.children || !containerElement.children.length) {
    return null;
  }
  const firstChild = containerElement.children[0];
  if (!firstChild || !firstChild.classList || !firstChild.classList.contains('reader-chunk')) {
    return null;
  }

  const chunkEls = [];
  const chunkIndexByEl = new WeakMap();
  const chunkEntries = [];
  const wordMeta = [];
  const wordSpans = [];

  let fullText = '';
  let lastBlockElement = null;
  let currentLen = 0;
  let trailingWhitespace = false;
  let trailingNewlines = 0;
  let pendingBreak = '';

  function syncChunkElements() {
    const children = containerElement.children;
    for (let i = chunkEls.length; i < children.length; i += 1) {
      const el = children[i];
      chunkIndexByEl.set(el, i);
      chunkEls.push(el);
    }
  }

  syncChunkElements();

  function indexNextChunk() {
    syncChunkElements();
    const chunkIdx = chunkEntries.length;
    if (chunkIdx >= chunkEls.length) return null;

    const chunkEl = chunkEls[chunkIdx];
    const startWordIndex = wordMeta.length;
    const chunkCharStart = currentLen;
    const deltaParts = [];
    const runs = collectTextRuns(chunkEl);

    for (let r = 0; r < runs.length; r += 1) {
      const run = runs[r];
      const text = run.node.nodeValue;
      if (!text) continue;

      const parentBlock = run.block;
      const afterBr = run.afterBr;

      if (!run.nonWs) {
        if (currentLen > 0) {
          if (afterBr || (pendingBreak === '\n' && (text.includes('\n') || text.includes('\r')))) {
            pendingBreak = '\n';
          } else if (!pendingBreak) {
            pendingBreak = ' ';
          }
        }
        continue;
      }

      const startsWithWs = isWsAt(text, 0);

      if (parentBlock && lastBlockElement && parentBlock !== lastBlockElement) {
        if (trailingNewlines < 2) {
          const needed = 2 - trailingNewlines;
          deltaParts.push(needed === 2 ? '\n\n' : '\n');
          currentLen += needed;
          trailingNewlines = 2;
          trailingWhitespace = true;
        }
        pendingBreak = '';
      } else if (currentLen > 0 && (afterBr || pendingBreak === '\n')) {
        if (trailingNewlines < 1 && !startsWithWs) {
          deltaParts.push('\n');
          currentLen += 1;
          trailingNewlines = 1;
          trailingWhitespace = true;
        }
        pendingBreak = '';
      } else if (currentLen > 0 && pendingBreak && !trailingWhitespace && !startsWithWs) {
        deltaParts.push(' ');
        currentLen += 1;
        trailingWhitespace = true;
        trailingNewlines = 0;
        pendingBreak = '';
      } else {
        pendingBreak = '';
      }
      lastBlockElement = parentBlock;

      const tLen = text.length;
      let i = 0;
      let lastIndex = 0;
      while (i < tLen) {
        while (i < tLen && isWsAt(text, i)) i += 1;
        if (i >= tLen) break;

        if (i > lastIndex) {
          const whitespace = text.slice(lastIndex, i);
          deltaParts.push(whitespace);
          currentLen += whitespace.length;
          const lastChar = whitespace.charCodeAt(whitespace.length - 1);
          trailingWhitespace = isWsAt(whitespace, whitespace.length - 1);
          trailingNewlines = lastChar === 10
            ? (whitespace.length >= 2 && whitespace.charCodeAt(whitespace.length - 2) === 10 ? 2 : 1)
            : 0;
        }

        const wordPosStart = i;
        while (i < tLen && !isWsAt(text, i)) i += 1;
        const wordText = text.slice(wordPosStart, i);
        const wordIndex = wordMeta.length;
        const wordStart = currentLen;
        deltaParts.push(wordText);
        currentLen += wordText.length;
        wordMeta.push({
          index: wordIndex,
          text: wordText,
          start: wordStart,
          end: currentLen,
          element: null,
          chunkIdx
        });
        wordSpans.push(null);
        lastIndex = i;
        trailingWhitespace = false;
        trailingNewlines = 0;
      }

      if (lastIndex < tLen) {
        const trailing = text.slice(lastIndex);
        deltaParts.push(trailing);
        currentLen += trailing.length;
        const lastChar = trailing.charCodeAt(trailing.length - 1);
        trailingWhitespace = isWsAt(trailing, trailing.length - 1);
        trailingNewlines = lastChar === 10
          ? (trailing.length >= 2 && trailing.charCodeAt(trailing.length - 2) === 10 ? 2 : 1)
          : 0;
      }
    }

    const deltaText = deltaParts.join('');
    fullText += deltaText;

    const entry = {
      el: chunkEl,
      startWordIndex,
      endWordIndex: wordMeta.length,
      startCharOffset: chunkCharStart,
      endCharOffset: currentLen,
      tokenized: false
    };
    chunkEntries.push(entry);
    return { entry, deltaText, startOffset: chunkCharStart };
  }

  function indexUpToChunk(targetChunkIdx) {
    syncChunkElements();
    while (chunkEntries.length <= targetChunkIdx && chunkEntries.length < chunkEls.length) {
      indexNextChunk();
    }
  }

  function indexUpToWord(targetWordIdx) {
    syncChunkElements();
    while (wordMeta.length <= targetWordIdx && chunkEntries.length < chunkEls.length) {
      indexNextChunk();
    }
  }

  function tokenizeChunkIndex(chunkIdx, documentObject = document) {
    indexUpToChunk(chunkIdx);
    const entry = chunkEntries[chunkIdx];
    if (!entry || entry.tokenized) return false;
    entry.tokenized = true;
    const result = tokenizeReaderDOM(entry.el, documentObject, {
      startWordIndex: entry.startWordIndex,
      skipUnwrap: true
    });
    const count = result.spans.length;
    for (let i = 0; i < count; i += 1) {
      const idx = entry.startWordIndex + i;
      const span = result.spans[i];
      wordSpans[idx] = span;
      if (wordMeta[idx]) wordMeta[idx].element = span;
    }
    return true;
  }

  function tokenizeElement(element, documentObject = document) {
    if (!element || typeof element.closest !== 'function') return false;
    const chunkEl = element.closest('.reader-chunk');
    if (!chunkEl) return false;
    syncChunkElements();
    const chunkIdx = chunkIndexByEl.get(chunkEl);
    if (chunkIdx === undefined) return false;
    return tokenizeChunkIndex(chunkIdx, documentObject);
  }

  return {
    wordMeta,
    wordSpans,
    chunkEntries,
    get text() { return fullText; },
    hasMore() {
      syncChunkElements();
      return chunkEntries.length < chunkEls.length;
    },
    indexNextChunk,
    indexUpToChunk,
    indexUpToWord,
    tokenizeChunkIndex,
    tokenizeElement
  };
}
