import { MAX_EXTRACTED_TEXT_CHARS } from './constants.mjs';
import { escapeHtml } from './utils.mjs';
import { Marked } from '../vendor/marked.esm.mjs';

const RESERVED_DOM_IDS = new Set([
  'app', 'progressbar', 'sheetbackdrop', 'mobilefab', 'inputview', 'pastearea',
  'readbtn', 'clearbtn', 'statusmessage', 'readerview', 'backbtn', 'toolbar',
  'bottomsheethandle', 'settingsdrawer', 'themesettingssummary', 'themesettingspanel',
  'arrowleft', 'presetwindow', 'presettrack', 'arrowright',
  'presetdots', 'modelight', 'modedark', 'textsettingspanel', 'lineheightinput',
  'lineheightval', 'letterspacinginput', 'letterspacingval', 'margininput', 'marginval',
  'listensettingspanel', 'ttsbtn', 'ttsstopbtn', 'voiceselect', 'voicerateval',
  'voicerateinput', 'readercontent', 'readerstatusmessage', 'audioplayerbar',
  'audioplaypausebtn', 'audiostopbtn', 'audiostatustext', 'audiospeedbtn',
  'gesturehint', 'gesturehinttext', 'gesturehintsub', 'loader', 'liveannouncer'
]);

// ASCII lookup tables (128 bytes each) for branch-free single-pass scanning.
const SAFE_URL_ASCII = new Uint8Array(128);
for (const ch of "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#@!$()*+,;=") {
  SAFE_URL_ASCII[ch.charCodeAt(0)] = 1;
}

const ASCII_PUNCT = new Uint8Array(128);
for (const ch of '!"#$%&\'()*+,-./:;<=>?@[\\]^_`{|}~') {
  ASCII_PUNCT[ch.charCodeAt(0)] = 1;
}

const INLINE_TRIGGER = new Uint8Array(128);
for (const ch of '`*_[!\\<&"\'~\n>') {
  INLINE_TRIGGER[ch.charCodeAt(0)] = 1;
}

const NAMED_HTML_ENTITIES = {
  '&amp;': '&',
  '&lt;': '<',
  '&gt;': '>',
  '&quot;': '"',
  '&apos;': "'",
  '&colon;': ':',
  '&tab;': '\t',
  '&newline;': '\n',
  '&sol;': '/',
  '&bsol;': '\\',
  '&nbsp;': '\u00A0'
};

let cachedEntityDecoder = null;

function decodeHtmlAttributeValue(value) {
  const str = String(value);
  if (!str.includes('&')) return str;
  let decoded = str;
  if (decoded.includes('&#')) {
    decoded = decoded
      .replace(/&#(\d+);?/g, (match, dec) => {
        const code = Number.parseInt(dec, 10);
        return Number.isFinite(code) && code >= 0 && code <= 0x10FFFF ? String.fromCodePoint(code) : match;
      })
      .replace(/&#x([0-9a-f]+);?/gi, (match, hex) => {
        const code = Number.parseInt(hex, 16);
        return Number.isFinite(code) && code >= 0 && code <= 0x10FFFF ? String.fromCodePoint(code) : match;
      });
  }
  if (decoded.includes(';')) {
    decoded = decoded.replace(/&(?:amp|lt|gt|quot|apos|colon|tab|newline|sol|bsol|nbsp);/gi, entity => (
      NAMED_HTML_ENTITIES[entity.toLowerCase()] || entity
    ));
    if (typeof document !== 'undefined' && /&[a-z][a-z0-9]+;/i.test(decoded)) {
      if (!cachedEntityDecoder) cachedEntityDecoder = document.createElement('textarea');
      cachedEntityDecoder.innerHTML = decoded;
      return cachedEntityDecoder.value;
    }
  }
  return decoded;
}

function isAllowedProtocol(str) {
  const len = str.length;
  if (len === 0) return false;
  const c0 = str.charCodeAt(0);
  if (c0 === 47 || c0 === 35) return true; // '/' or '#'
  const lc0 = c0 | 32;
  if (lc0 === 104) { // 'h' -> http: or https:
    if (len >= 5 && (str.charCodeAt(1) | 32) === 116 && (str.charCodeAt(2) | 32) === 116 && (str.charCodeAt(3) | 32) === 112) {
      const c4 = str.charCodeAt(4);
      if (c4 === 58) return true; // http:
      if ((c4 | 32) === 115 && len >= 6 && str.charCodeAt(5) === 58) return true; // https:
    }
    return false;
  }
  if (lc0 === 102) { // 'f' -> ftp:
    return len >= 4 && (str.charCodeAt(1) | 32) === 116 && (str.charCodeAt(2) | 32) === 112 && str.charCodeAt(3) === 58;
  }
  if (lc0 === 109) { // 'm' -> mailto:
    return len >= 7 &&
      (str.charCodeAt(1) | 32) === 97 &&
      (str.charCodeAt(2) | 32) === 105 &&
      (str.charCodeAt(3) | 32) === 108 &&
      (str.charCodeAt(4) | 32) === 116 &&
      (str.charCodeAt(5) | 32) === 111 &&
      str.charCodeAt(6) === 58;
  }
  return false;
}

export function normalizeSafeLinkHref(escapedUrl) {
  if (!escapedUrl || typeof escapedUrl !== 'string') return null;
  let cleanUrl = escapedUrl.includes('&') ? decodeHtmlAttributeValue(escapedUrl) : escapedUrl;
  const rawLen = cleanUrl.length;
  if (rawLen === 0) return null;
  if (cleanUrl.charCodeAt(0) <= 32 || cleanUrl.charCodeAt(rawLen - 1) <= 32) {
    cleanUrl = cleanUrl.trim();
    if (!cleanUrl) return null;
  }
  if (cleanUrl.charCodeAt(0) === 47 && cleanUrl.charCodeAt(1) === 47) return null;
  if (!isAllowedProtocol(cleanUrl)) return null;

  let allDirectSafe = true;
  const len = cleanUrl.length;
  for (let i = 0; i < len; i += 1) {
    const code = cleanUrl.charCodeAt(i);
    if (code <= 0x1F || code === 0x7F) return null;
    if (allDirectSafe && (code >= 128 || SAFE_URL_ASCII[code] === 0)) {
      allDirectSafe = false;
    }
  }
  if (allDirectSafe) return cleanUrl;

  try {
    return escapeHtml(encodeURI(cleanUrl).replace(/%25([0-9A-Fa-f]{2})/g, '%$1'));
  } catch (err) {
    return null;
  }
}

const SMART_HEADING_RE = /^[A-Z][A-Z0-9 \t:—–-]{2,55}[A-Z0-9]$/;
const SMART_HEADING_ACRONYM_RE = /^[A-Z0-9]{2,6}(?:[ \t]+(?:AND|OR)[ \t]+[A-Z0-9]{2,6})+$/i;
const SMART_HEADING_EXCLUDED_RE = /^(?:PLEASE|NOTE|WARNING|CAUTION|DO NOT|NOTICE)\b/i;

function isSmartHeading(trimmed) {
  if (typeof trimmed !== 'string') return false;
  const len = trimmed.length;
  if (len < 4 || len > 55) return false;
  const first = trimmed.charCodeAt(0);
  if (first < 65 || first > 90) return false;
  const last = trimmed.charCodeAt(len - 1);
  if (!((last >= 65 && last <= 90) || (last >= 48 && last <= 57))) return false;
  if (trimmed.includes('\n') || trimmed.includes('\r')) return false;
  if (!SMART_HEADING_RE.test(trimmed)) return false;
  if (SMART_HEADING_ACRONYM_RE.test(trimmed)) return false;
  if (SMART_HEADING_EXCLUDED_RE.test(trimmed)) return false;
  let wordCount = 0;
  let hasLongWord = false;
  let wordLen = 0;
  for (let i = 0; i <= len; i += 1) {
    const code = i < len ? trimmed.charCodeAt(i) : 32;
    if (code === 32 || code === 9) {
      if (wordLen > 0) {
        wordCount += 1;
        if (wordLen >= 4) hasLongWord = true;
        wordLen = 0;
      }
    } else {
      wordLen += 1;
    }
  }
  return hasLongWord || wordCount >= 2;
}

function extractTokenText(token) {
  if (!token) return '';
  if (Array.isArray(token.tokens) && token.tokens.length) {
    let out = '';
    for (let i = 0; i < token.tokens.length; i += 1) {
      out += extractTokenText(token.tokens[i]);
    }
    return out;
  }
  return token.text || '';
}

function slugifyHeadingUnicode(text) {
  return String(text || '')
    .toLowerCase()
    .trim()
    .replace(/[^\p{L}\p{N}\s-]/gu, '')
    .replace(/\s+/g, '-')
    .replace(/-+/g, '-')
    .replace(/^-|-$/g, '');
}

const SLUG_BUF = new Uint8Array(256);

function slugifyHeading(text) {
  const str = String(text || '');
  const len = str.length;
  if (len <= 256) {
    let outLen = 0;
    let pendingDash = false;
    let asciiOnly = true;
    for (let i = 0; i < len; i += 1) {
      const code = str.charCodeAt(i);
      if (code >= 128) {
        asciiOnly = false;
        break;
      }
      if (code >= 65 && code <= 90) {
        if (pendingDash && outLen > 0) SLUG_BUF[outLen++] = 45;
        pendingDash = false;
        SLUG_BUF[outLen++] = code + 32;
      } else if ((code >= 97 && code <= 122) || (code >= 48 && code <= 57)) {
        if (pendingDash && outLen > 0) SLUG_BUF[outLen++] = 45;
        pendingDash = false;
        SLUG_BUF[outLen++] = code;
      } else if (code === 45 || code === 32 || code === 9 || code === 10 || code === 13 || code === 12) {
        if (outLen > 0) pendingDash = true;
      }
    }
    if (asciiOnly) {
      if (outLen === 0) return '';
      let out = '';
      // Build in one apply call (max 256 chars, well under JS argument limit)
      const codes = SLUG_BUF.subarray(0, outLen);
      out = String.fromCharCode.apply(null, codes);
      return out;
    }
    return slugifyHeadingUnicode(str);
  }
  return slugifyHeadingUnicode(str);
}

function allocateHeadingId(rawText, lineIndex, usedHeadingIds, headingCounters) {
  const baseSlug = slugifyHeading(rawText) || `heading-${lineIndex}`;
  let id = baseSlug;
  if (usedHeadingIds.has(id) || RESERVED_DOM_IDS.has(id)) {
    let counter = (headingCounters && headingCounters.get(baseSlug)) || 1;
    while (usedHeadingIds.has(`${baseSlug}-${counter}`) || RESERVED_DOM_IDS.has(`${baseSlug}-${counter}`)) {
      counter += 1;
    }
    id = `${baseSlug}-${counter}`;
    if (headingCounters) headingCounters.set(baseSlug, counter + 1);
  }
  usedHeadingIds.add(id);
  return id;
}

// Escape text matching marked's inline text behavior: preserve valid HTML entities, escape &, <, >, ", '.
function escapeMarkdownText(text) {
  const len = text.length;
  let result = '';
  let lastIndex = 0;
  for (let i = 0; i < len; i += 1) {
    const code = text.charCodeAt(i);
    let replacement;
    if (code === 38) {
      // Preserve existing valid HTML entity like &amp; &copy; &#39; &#x27;
      let j = i + 1;
      let isEntity = false;
      if (j < len && text.charCodeAt(j) === 35) { // '#'
        j += 1;
        if (j < len && (text.charCodeAt(j) === 120 || text.charCodeAt(j) === 88)) {
          j += 1;
          const hexStart = j;
          while (j < len && j - hexStart < 7) {
            const c = text.charCodeAt(j);
            if ((c >= 48 && c <= 57) || (c >= 65 && c <= 70) || (c >= 97 && c <= 102)) j += 1;
            else break;
          }
          if (j > hexStart && j < len && text.charCodeAt(j) === 59) isEntity = true;
        } else {
          const decStart = j;
          while (j < len && j - decStart < 8) {
            const c = text.charCodeAt(j);
            if (c >= 48 && c <= 57) j += 1;
            else break;
          }
          if (j > decStart && j < len && text.charCodeAt(j) === 59) isEntity = true;
        }
      } else {
        const nameStart = j;
        while (j < len && j - nameStart < 32) {
          const c = text.charCodeAt(j);
          if ((c >= 65 && c <= 90) || (c >= 97 && c <= 122) || (c >= 48 && c <= 57)) j += 1;
          else break;
        }
        if (j > nameStart && j < len && text.charCodeAt(j) === 59) isEntity = true;
      }
      if (isEntity) {
        i = j;
        continue;
      }
      replacement = '&amp;';
    } else if (code === 60) replacement = '&lt;';
    else if (code === 62) replacement = '&gt;';
    else if (code === 34) replacement = '&quot;';
    else if (code === 39) replacement = '&#39;';
    else continue;

    if (lastIndex !== i) result += text.slice(lastIndex, i);
    result += replacement;
    lastIndex = i + 1;
  }
  if (lastIndex === 0) return text;
  if (lastIndex < len) result += text.slice(lastIndex);
  return result;
}

function escapeCodeHtml(text) {
  const len = text.length;
  let result = '';
  let lastIndex = 0;
  for (let i = 0; i < len; i += 1) {
    const code = text.charCodeAt(i);
    let replacement;
    if (code === 38) replacement = '&amp;';
    else if (code === 60) replacement = '&lt;';
    else if (code === 62) replacement = '&gt;';
    else if (code === 34) replacement = '&quot;';
    else if (code === 39) replacement = '&#39;';
    else continue;
    if (lastIndex !== i) result += text.slice(lastIndex, i);
    result += replacement;
    lastIndex = i + 1;
  }
  if (lastIndex === 0) return text;
  if (lastIndex < len) result += text.slice(lastIndex);
  return result;
}

function buildEmStrongIndex(fullMaskedSrc, endReg, delimChar) {
  const events = [];
  endReg.lastIndex = 0;
  let match;
  while ((match = endReg.exec(fullMaskedSrc)) !== null) {
    const rDelim = match[1] || match[2] || match[3] || match[4] || match[5] || match[6];
    if (!rDelim) continue;
    events.push({
      index: match.index,
      isOpenOnly: Boolean(match[3] || match[4]),
      rLength: rDelim.length
    });
  }
  const n = events.length;
  const prefixBal = new Int32Array(n + 1);
  const suffixCloseChars = new Int32Array(n + 1);
  const suffixMinBal = new Int32Array(n + 1);

  for (let i = 0; i < n; i += 1) {
    const ev = events[i];
    prefixBal[i + 1] = prefixBal[i] + (ev.isOpenOnly ? ev.rLength : -ev.rLength);
  }
  suffixMinBal[n] = 0x7FFFFFFF;
  for (let i = n - 1; i >= 0; i -= 1) {
    const ev = events[i];
    suffixCloseChars[i] = suffixCloseChars[i + 1] + (ev.isOpenOnly ? 0 : ev.rLength);
    const balAtI = prefixBal[i + 1];
    suffixMinBal[i] = balAtI < suffixMinBal[i + 1] ? balAtI : suffixMinBal[i + 1];
  }
  const hasOppositeDouble = delimChar === '*' ? fullMaskedSrc.includes('__') : fullMaskedSrc.includes('**');
  return { events, prefixBal, suffixCloseChars, suffixMinBal, hasOppositeDouble };
}

function findFirstEventAtOrAfter(events, offset) {
  let low = 0;
  let high = events.length;
  while (low < high) {
    const mid = (low + high) >> 1;
    if (events[mid].index < offset) low = mid + 1;
    else high = mid;
  }
  return low;
}

function createMarkedInstance() {
  const emStrongIndexCache = { source: null, '*': null, _: null };
  const instance = new Marked();
  instance.use({
    gfm: true,
    breaks: false,
    tokenizer: {
      emStrong(src, maskedSrc, prevChar = '') {
        const match = this.rules.inline.emStrongLDelim.exec(src);
        if (!match) return;
        if (match[3] && prevChar.match(this.rules.other.unicodeAlphaNumeric)) return;
        const nextChar = match[1] || match[2] || '';
        if (!nextChar || !prevChar || this.rules.inline.punctuation.exec(prevChar)) {
          const lLength = [...match[0]].length - 1;
          const delimChar = match[0][0];
          const endReg = delimChar === '*' ? this.rules.inline.emStrongRDelimAst : this.rules.inline.emStrongRDelimUnd;
          if (maskedSrc && maskedSrc.length >= 64) {
            let cached = emStrongIndexCache.source === maskedSrc ? emStrongIndexCache[delimChar] : null;
            if (!cached) {
              if (emStrongIndexCache.source !== maskedSrc) {
                emStrongIndexCache.source = maskedSrc;
                emStrongIndexCache['*'] = null;
                emStrongIndexCache._ = null;
              }
              cached = buildEmStrongIndex(maskedSrc, endReg, delimChar);
              emStrongIndexCache[delimChar] = cached;
            }
            const offset = Math.max(0, maskedSrc.length - src.length + lLength);
            const k = findFirstEventAtOrAfter(cached.events, offset);
            if (k >= cached.events.length || cached.suffixCloseChars[k] < lLength) {
              return;
            }
            if (!cached.hasOppositeDouble && lLength + (cached.suffixMinBal[k] - cached.prefixBal[k]) > 0) {
              return;
            }
          }
        }
        return false;
      },
      url(src) {
        const cap = this.rules.inline.url.exec(src);
        if (!cap) return;
        let text;
        let href;
        if (cap[2] === '@') {
          text = cap[0];
          href = `mailto:${text}`;
        } else {
          let prevCapZero;
          do {
            prevCapZero = cap[0];
            cap[0] = this.rules.inline._backpedal.exec(cap[0])?.[0] ?? '';
          } while (prevCapZero !== cap[0]);
          text = cap[0];
          if (cap[1] && cap[1].toLowerCase() === 'www.') {
            href = `http://${cap[0]}`;
          } else {
            href = cap[0];
          }
        }
        return {
          type: 'link',
          raw: cap[0],
          text,
          href,
          tokens: [
            {
              type: 'text',
              raw: text,
              text
            }
          ]
        };
      },
      inlineText(src) {
        const cap = this.rules.inline.text.exec(src);
        if (!cap) return;
        let raw = cap[0];
        if (!this.lexer.state.inLink && raw.length > 4) {
          const upperUrlMatch = /(?:https?:\/\/|ftp:\/\/|www\.)/i.exec(raw.slice(1));
          if (upperUrlMatch) {
            raw = raw.slice(0, upperUrlMatch.index + 1);
          }
        }
        return {
          type: 'text',
          raw,
          text: raw,
          escaped: this.lexer.state.inRawBlock
        };
      }
    },
    renderer: {
      heading(token) {
        const rawId = token.headingId !== undefined ? token.headingId : `heading-${Math.random().toString(36).slice(2, 11)}`;
        const id = escapeHtml(String(rawId));
        const content = this.parser.parseInline(token.tokens);
        return `<h${token.depth} id="${id}">${content}</h${token.depth}>\n`;
      },
      link(token) {
        const safeHref = normalizeSafeLinkHref(token.href);
        const text = this.parser.parseInline(token.tokens);
        if (!safeHref) return text;
        if (safeHref.startsWith('#')) {
          return `<a href="${safeHref}">${text}</a>`;
        }
        return `<a href="${safeHref}" target="_blank" rel="noopener noreferrer">${text}</a>`;
      },
      image(token) {
        return `[Image: ${escapeHtml(token.text || 'image')}]`;
      },
      html(token) {
        return escapeHtml(token.text);
      },
      table(token) {
        let header = '';
        let cell = '';
        for (let j = 0; j < token.header.length; j += 1) {
          cell += this.tablecell(token.header[j]);
        }
        header += this.tablerow({ text: cell });
        let body = '';
        for (let j = 0; j < token.rows.length; j += 1) {
          const row = token.rows[j];
          cell = '';
          for (let k = 0; k < row.length; k += 1) {
            cell += this.tablecell(row[k]);
          }
          body += this.tablerow({ text: cell });
        }
        if (body) body = `<tbody>${body}</tbody>`;
        return `<div class="table-wrap"><table>\n<thead>\n${header}</thead>\n${body}</table></div>\n`;
      },
      list(token) {
        const tag = token.ordered ? 'ol' : 'ul';
        const startAttr = token.ordered && token.start !== 1 && token.start !== '' && token.start !== undefined
          ? ` start="${token.start}"`
          : '';
        let body = '';
        for (const item of token.items) {
          body += this.listitem(item);
        }
        return `<${tag}${startAttr}>${body}</${tag}>\n`;
      },
      listitem(item) {
        const parsed = this.parser.parse(item.tokens, !!item.loose);
        if (!item.task) {
          return `<li>${parsed}</li>`;
        }
        const checkbox = `<input ${item.checked ? 'checked="" ' : ''}disabled="" type="checkbox"> `;
        const body = item.loose && parsed.startsWith('<p>')
          ? `<p>${checkbox}${parsed.slice(3)}`
          : `${checkbox}${parsed}`;
        return `<li>${body}</li>`;
      }
    }
  });
  return {
    instance,
    clearCache() {
      emStrongIndexCache.source = null;
      emStrongIndexCache['*'] = null;
      emStrongIndexCache._ = null;
    }
  };
}

const { instance: defaultMarkedInstance, clearCache: clearMarkedCache } = createMarkedInstance();

function countNewlines(str) {
  if (!str) return 0;
  let count = 0;
  for (let i = 0; i < str.length; i += 1) {
    if (str.charCodeAt(i) === 10) count += 1;
  }
  return count;
}

// --- Linear-time O(n) CommonMark/GFM fast-path parser ---

function isSpaceOrTab(code) {
  return code === 32 || code === 9;
}

function isWsChar(code) {
  return code === 32 || code === 9 || code === 10 || code === 13 || code === 12 || code === 160;
}

function isPunctCode(code) {
  if (code < 128) return ASCII_PUNCT[code] === 1;
  return /[\p{P}\p{S}]/u.test(String.fromCharCode(code));
}

const OPENERS_BOTTOM = new Int32Array(12);
const INLINE_RESULT = { html: '', plain: '' };
// V8 SIMD-accelerated pre-scan for any Markdown inline syntax, HTML escaping, hard break, or bare autolink.
const INLINE_ANY_SPECIAL_RE = /[`*_![\\<&"'>~]| {2}\n|:\/\/|www\.|\S@\S/i;
const HAS_CLOSER_AST_RE = /\S\*/;
const HAS_CLOSER_UND_RE = /\S_/;

function findMatchingCodeSpanClose(src, start, tickCount) {
  const len = src.length;
  let i = start;
  while (i < len) {
    const idx = src.indexOf('`', i);
    if (idx === -1) return -1;
    let end = idx + 1;
    while (end < len && src.charCodeAt(end) === 96) end += 1;
    if (end - idx === tickCount) return idx;
    i = end;
  }
  return -1;
}

function parseCodeSpanContent(raw) {
  const normalized = raw.includes('\n') ? raw.replace(/\n/g, ' ') : raw;
  if (
    normalized.length >= 2 &&
    normalized.charCodeAt(0) === 32 &&
    normalized.charCodeAt(normalized.length - 1) === 32
  ) {
    let allSpaces = true;
    for (let i = 0; i < normalized.length; i += 1) {
      if (normalized.charCodeAt(i) !== 32) {
        allSpaces = false;
        break;
      }
    }
    if (!allSpaces) return normalized.slice(1, -1);
  }
  return normalized;
}

function parseInlineWithMarked(src, extractPlain) {
  try {
    if (!extractPlain) return defaultMarkedInstance.parseInline(src);
    const opts = defaultMarkedInstance.defaults;
    const tokens = defaultMarkedInstance.Lexer.lexInline(src, opts);
    INLINE_RESULT.html = defaultMarkedInstance.Parser.parseInline(tokens, opts);
    INLINE_RESULT.plain = extractTokenText({ tokens });
    return INLINE_RESULT;
  } finally {
    clearMarkedCache();
  }
}

function buildBracketMatchMap(src) {
  const len = src.length;
  const map = new Map();
  const stack = [];
  const failedTicks = new Set();
  let p = 0;
  while (p < len) {
    const c = src.charCodeAt(p);
    if (c === 92 && p + 1 < len) {
      p += 2;
      continue;
    }
    if (c === 96) {
      let te = p + 1;
      while (te < len && src.charCodeAt(te) === 96) te += 1;
      const tickCount = te - p;
      if (!failedTicks.has(tickCount)) {
        const cl = findMatchingCodeSpanClose(src, te, tickCount);
        if (cl !== -1) {
          p = cl + tickCount;
          continue;
        }
        failedTicks.add(tickCount);
      }
      p = te;
      continue;
    }
    if (c === 91) {
      stack.push(p);
    } else if (c === 93 && stack.length > 0) {
      map.set(stack.pop(), p);
    }
    p += 1;
  }
  return map;
}

function buildParenMatchMap(src, startFrom) {
  const len = src.length;
  const map = new Map();
  const stack = [];
  let p = startFrom;
  while (p < len) {
    const c = src.charCodeAt(p);
    if (c === 92 && p + 1 < len) {
      p += 2;
      continue;
    }
    if (c === 40) {
      stack.push(p);
      while (p + 1 < len && isSpaceOrTab(src.charCodeAt(p + 1))) p += 1;
    } else if (c === 41 && stack.length > 0) {
      const openPos = stack.pop();
      map.set(openPos, { destEnd: p, closeParen: p, hasTitle: false });
    } else if (c === 32 || c === 9 || c === 10 || c === 13) {
      const wsPos = p;
      while (p + 1 < len && isWsChar(src.charCodeAt(p + 1))) p += 1;
      if (stack.length > 0 && p + 1 < len) {
        const nextChar = src.charCodeAt(p + 1);
        if (nextChar === 41) {
          const openPos = stack.pop();
          map.set(openPos, { destEnd: wsPos, closeParen: p + 1, hasTitle: false });
          p += 1;
        } else if (nextChar === 34 || nextChar === 39 || nextChar === 40) {
          const openPos = stack.pop();
          map.set(openPos, { destEnd: wsPos, closeParen: -1, hasTitle: true });
        }
      }
      stack.length = 0;
    }
    p += 1;
  }
  return map;
}

function findMatchingTildeClose(src, start, count, failedTickCounts) {
  const len = src.length;
  let p = start;
  while (p < len) {
    const c = src.charCodeAt(p);
    if (c === 92 && p + 1 < len) {
      p += 2;
      continue;
    }
    if (c === 96) {
      let te = p + 1;
      while (te < len && src.charCodeAt(te) === 96) te += 1;
      const tc = te - p;
      if (!failedTickCounts || !failedTickCounts.has(tc)) {
        const cl = findMatchingCodeSpanClose(src, te, tc);
        if (cl !== -1) {
          p = cl + tc;
          continue;
        }
        if (failedTickCounts) failedTickCounts.add(tc);
      }
      p = te;
      continue;
    }
    if (c === 126) {
      let end = p + 1;
      while (end < len && src.charCodeAt(end) === 126) end += 1;
      if (end - p === count && p > start && !isWsChar(src.charCodeAt(p - 1))) {
        return p;
      }
      p = end;
      continue;
    }
    p += 1;
  }
  return -1;
}

// Parse inline Markdown in strictly O(n) time.
// 1) V8 SIMD regex immediately returns plain text with ZERO allocations.
// 2) Single-pass direct string builder handles code spans, links, images, and non-nested emphasis.
// 3) Compact offset-based CommonMark delimiter stack handles nested/unclosed emphasis in O(n) with
//    zero slicing for unmatched delimiters.
function parseInlineFast(src, extractPlain = false, inLink = false) {
  const len = src.length;
  if (len === 0) {
    if (extractPlain) {
      INLINE_RESULT.html = '';
      INLINE_RESULT.plain = '';
      return INLINE_RESULT;
    }
    return '';
  }

  // Ultra-fast SIMD plain-text return (covers ~90% of headings and prose paragraphs!)
  if (!INLINE_ANY_SPECIAL_RE.test(src)) {
    if (extractPlain) {
      INLINE_RESULT.html = src;
      INLINE_RESULT.plain = src;
      return INLINE_RESULT;
    }
    return src;
  }

  let out = '';
  let plainOut = '';
  let segs = null;
  let plainParts = null;
  // Compact parallel delimiter arrays (avoids allocating JS objects per delimiter)
  let dSegIdx = null;
  let dPlainIdx = null;
  let dChar = null;
  let dOrig = null;
  let dCount = null;
  let dFlags = null; // bit 1 = canOpen, bit 2 = canClose
  let dOpenTags = null;
  let dCloseTags = null;
  let hasAnyCloser = false;
  let checkedAstCloser = 0; // 0 = unknown, 1 = yes, -1 = no
  let checkedUndCloser = 0;
  let noCloseAngle = false;
  let failedTickCounts = null;
  let failedTildeMask = 0;
  let lastLinkSep = -2;
  let lastCloseParen = -2;
  let bracketMatchMap = null;
  let parenMatchMap = null;
  let textStart = 0;
  let plainSegDirty = false;

  const pushLiteral = (str) => {
    if (segs !== null) segs.push(str);
    else out += str;
  };

  const pushPlain = (str) => {
    if (!extractPlain) return;
    if (plainParts !== null) plainParts.push(str);
    else plainOut += str;
  };

  const flushText = (endIdx) => {
    if (endIdx <= textStart) return;
    const chunk = (textStart === 0 && endIdx === len) ? src : src.slice(textStart, endIdx);
    const escaped = plainSegDirty ? escapeMarkdownText(chunk) : chunk;
    pushLiteral(escaped);
    if (extractPlain) pushPlain(chunk);
    plainSegDirty = false;
  };

  const ensureDelimMode = () => {
    if (segs === null) {
      segs = out ? [out] : [];
      out = '';
      if (extractPlain) {
        plainParts = plainOut ? [plainOut] : [];
        plainOut = '';
      }
      dSegIdx = [];
      dPlainIdx = [];
      dChar = [];
      dOrig = [];
      dCount = [];
      dFlags = [];
      dOpenTags = [];
      dCloseTags = [];
    }
  };

  let i = 0;
  while (i < len) {
    const c = src.charCodeAt(i);

    if (c < 128 && INLINE_TRIGGER[c] === 0) {
      if (
        !inLink && (
          (c === 58 && i + 2 < len && src.charCodeAt(i + 1) === 47 && src.charCodeAt(i + 2) === 47) ||
          ((c === 119 || c === 87) && i + 3 < len && (src.charCodeAt(i + 1) | 32) === 119 && (src.charCodeAt(i + 2) | 32) === 119 && src.charCodeAt(i + 3) === 46) ||
          (c === 64 && i > 0 && i + 1 < len && !isWsChar(src.charCodeAt(i - 1)) && !isWsChar(src.charCodeAt(i + 1)))
        )
      ) {
        return parseInlineWithMarked(src, extractPlain);
      }
      i += 1;
      continue;
    }

    if (c >= 128) {
      i += 1;
      continue;
    }

    if (c === 38 || c === 34 || c === 39 || c === 62) {
      plainSegDirty = true;
      i += 1;
      continue;
    }

    if (c === 10) {
      if (i >= 2 && src.charCodeAt(i - 1) === 32 && src.charCodeAt(i - 2) === 32) {
        let trimEnd = i;
        while (trimEnd > textStart && src.charCodeAt(trimEnd - 1) === 32) trimEnd -= 1;
        flushText(trimEnd);
        pushLiteral('<br>');
        pushPlain('\n');
        i += 1;
        textStart = i;
        continue;
      }
      i += 1;
      continue;
    }

    if (c === 92) {
      if (i + 1 < len) {
        const next = src.charCodeAt(i + 1);
        if (next < 128 && ASCII_PUNCT[next] === 1) {
          flushText(i);
          const ch = src[i + 1];
          pushLiteral(escapeMarkdownText(ch));
          pushPlain(ch);
          i += 2;
          textStart = i;
          continue;
        }
        if (next === 10) {
          flushText(i);
          pushLiteral('<br>');
          pushPlain('\n');
          i += 2;
          textStart = i;
          continue;
        }
      }
      i += 1;
      continue;
    }

    if (c === 96) {
      let tickEnd = i + 1;
      while (tickEnd < len && src.charCodeAt(tickEnd) === 96) tickEnd += 1;
      const tickCount = tickEnd - i;
      if (!failedTickCounts || !failedTickCounts.has(tickCount)) {
        const closeIdx = findMatchingCodeSpanClose(src, tickEnd, tickCount);
        if (closeIdx !== -1) {
          flushText(i);
          const content = parseCodeSpanContent(src.slice(tickEnd, closeIdx));
          pushLiteral(`<code>${escapeCodeHtml(content)}</code>`);
          pushPlain(content);
          i = closeIdx + tickCount;
          textStart = i;
          continue;
        }
        if (!failedTickCounts) failedTickCounts = new Set();
        failedTickCounts.add(tickCount);
      }
      i = tickEnd;
      continue;
    }

    if (c === 60) {
      if (i + 1 < len && !noCloseAngle) {
        const next = src.charCodeAt(i + 1);
        const closeAngle = src.indexOf('>', i + 1);
        if (closeAngle === -1) {
          noCloseAngle = true;
        } else {
          const inner = src.slice(i + 1, closeAngle);
          if (!inLink && !inner.includes(' ') && !inner.includes('\n') && isAllowedProtocol(inner) && inner.includes(':')) {
            flushText(i);
            const safeHref = normalizeSafeLinkHref(inner);
            if (safeHref) {
              pushLiteral(`<a href="${safeHref}" target="_blank" rel="noopener noreferrer">${escapeMarkdownText(inner)}</a>`);
            } else {
              pushLiteral(escapeCodeHtml(src.slice(i, closeAngle + 1)));
            }
            pushPlain(inner);
            i = closeAngle + 1;
            textStart = i;
            continue;
          }
          if (
            (next >= 65 && next <= 90) ||
            (next >= 97 && next <= 122) ||
            next === 47 || next === 33 || next === 63
          ) {
            flushText(i);
            const rawTag = src.slice(i, closeAngle + 1);
            pushLiteral(escapeHtml(rawTag));
            pushPlain(rawTag);
            i = closeAngle + 1;
            textStart = i;
            continue;
          }
        }
      }
      plainSegDirty = true;
      i += 1;
      continue;
    }

    if (c === 91 || (c === 33 && i + 1 < len && src.charCodeAt(i + 1) === 91)) {
      if (lastLinkSep === -2) lastLinkSep = src.lastIndexOf('](');
      if (i >= lastLinkSep) {
        i += 1;
        continue;
      }
      const isImage = c === 33;
      const openIdx = isImage ? i + 1 : i;
      const labelStart = openIdx + 1;
      let j = labelStart;
      let bracketDepth = 1;
      let hasNestedLink = false;
      let labelSimple = true;
      if (bracketMatchMap !== null) {
        const matchedClose = bracketMatchMap.get(openIdx);
        if (matchedClose === undefined) {
          i += 1;
          continue;
        }
        j = matchedClose;
        bracketDepth = 0;
        labelSimple = false;
        if (!isImage && src.indexOf('[', labelStart) !== -1 && src.indexOf('[', labelStart) < j) {
          hasNestedLink = true;
        }
      } else {
        while (j < len && bracketDepth > 0) {
          const cj = src.charCodeAt(j);
          if (cj === 92 && j + 1 < len) {
            labelSimple = false;
            j += 2;
            continue;
          }
          if (cj === 96) {
            labelSimple = false;
            let te = j + 1;
            while (te < len && src.charCodeAt(te) === 96) te += 1;
            const tc = te - j;
            if (!failedTickCounts || !failedTickCounts.has(tc)) {
              const cl = findMatchingCodeSpanClose(src, te, tc);
              if (cl !== -1) {
                j = cl + tc;
                continue;
              }
              if (!failedTickCounts) failedTickCounts = new Set();
              failedTickCounts.add(tc);
            }
            j = te;
            continue;
          }
          if (cj === 91) {
            labelSimple = false;
            bracketDepth += 1;
            hasNestedLink = true;
          } else if (cj === 93) {
            bracketDepth -= 1;
            if (bracketDepth === 0) break;
          } else if (cj < 128 && (INLINE_TRIGGER[cj] === 1 || cj === 58 || cj === 119 || cj === 87 || cj === 64)) {
            labelSimple = false;
          }
          j += 1;
        }
        if (bracketDepth > 0 && len >= 64) {
          bracketMatchMap = buildBracketMatchMap(src);
        }
      }

      if (bracketDepth === 0 && j + 1 < len && src.charCodeAt(j + 1) === 40) {
        if (lastCloseParen === -2) lastCloseParen = src.lastIndexOf(')');
        if (j + 1 >= lastCloseParen) {
          i += 1;
          continue;
        }
        let k = j + 2;
        while (k < len && isSpaceOrTab(src.charCodeAt(k))) k += 1;
        let destStart = k;
        let destEnd = -1;
        let closeParen = -1;
        let hasTitle = false;

        if (k < len && src.charCodeAt(k) === 60) {
          const gt = src.indexOf('>', k + 1);
          if (gt !== -1 && !src.slice(k + 1, gt).includes('\n')) {
            destStart = k + 1;
            destEnd = gt;
            k = gt + 1;
            while (k < len && isSpaceOrTab(src.charCodeAt(k))) k += 1;
            if (k < len && src.charCodeAt(k) === 41) closeParen = k;
            else hasTitle = true;
          }
        } else if (parenMatchMap !== null) {
          const matched = parenMatchMap.get(j + 1);
          if (matched !== undefined) {
            destEnd = matched.destEnd;
            closeParen = matched.closeParen;
            hasTitle = matched.hasTitle;
          }
        } else {
          let parenDepth = 0;
          while (k < len) {
            const ck = src.charCodeAt(k);
            if (ck === 92 && k + 1 < len) {
              k += 2;
              continue;
            }
            if (ck === 40) {
              parenDepth += 1;
            } else if (ck === 41) {
              if (parenDepth === 0) {
                destEnd = k;
                closeParen = k;
                break;
              }
              parenDepth -= 1;
            } else if (ck === 32 || ck === 9 || ck === 10) {
              destEnd = k;
              while (k < len && isWsChar(src.charCodeAt(k))) k += 1;
              if (k < len && src.charCodeAt(k) === 41) {
                closeParen = k;
              } else if (k < len && (src.charCodeAt(k) === 34 || src.charCodeAt(k) === 39 || src.charCodeAt(k) === 40)) {
                hasTitle = true;
              }
              break;
            }
            k += 1;
          }
          if (closeParen === -1 && !hasTitle && k >= len && len >= 64) {
            parenMatchMap = buildParenMatchMap(src, j + 1);
          }
        }

        if (hasTitle || (hasNestedLink && !isImage)) {
          return parseInlineWithMarked(src, extractPlain);
        }

        if (closeParen !== -1 && destEnd >= destStart) {
          flushText(i);
          const label = src.slice(labelStart, j);
          if (isImage) {
            pushLiteral(`[Image: ${escapeHtml(label || 'image')}]`);
            pushPlain(label);
          } else {
            const rawHref = src.slice(destStart, destEnd);
            const safeHref = normalizeSafeLinkHref(rawHref);
            let innerHtml;
            let innerPlain;
            if (labelSimple) {
              innerHtml = label;
              innerPlain = label;
            } else if (extractPlain) {
              const savedHtml = INLINE_RESULT.html;
              const savedPlain = INLINE_RESULT.plain;
              const innerRes = parseInlineFast(label, true, true);
              innerHtml = innerRes.html;
              innerPlain = innerRes.plain;
              INLINE_RESULT.html = savedHtml;
              INLINE_RESULT.plain = savedPlain;
            } else {
              innerHtml = parseInlineFast(label, false, true);
            }
            if (!safeHref) {
              pushLiteral(innerHtml);
            } else if (safeHref.charCodeAt(0) === 35) {
              pushLiteral(`<a href="${safeHref}">${innerHtml}</a>`);
            } else {
              pushLiteral(`<a href="${safeHref}" target="_blank" rel="noopener noreferrer">${innerHtml}</a>`);
            }
            if (extractPlain) pushPlain(innerPlain);
          }
          i = closeParen + 1;
          textStart = i;
          continue;
        }
      }
      i += 1;
      continue;
    }

    if (c === 126) {
      let runEnd = i + 1;
      while (runEnd < len && src.charCodeAt(runEnd) === 126) runEnd += 1;
      const count = runEnd - i;
      if (
        (count === 1 || count === 2) &&
        (failedTildeMask & count) === 0 &&
        runEnd < len &&
        !isWsChar(src.charCodeAt(runEnd))
      ) {
        if (!failedTickCounts) failedTickCounts = new Set();
        const closeIdx = findMatchingTildeClose(src, runEnd, count, failedTickCounts);
        if (closeIdx !== -1 && closeIdx > runEnd) {
          flushText(i);
          const inner = src.slice(runEnd, closeIdx);
          if (extractPlain) {
            const savedHtml = INLINE_RESULT.html;
            const savedPlain = INLINE_RESULT.plain;
            const innerRes = parseInlineFast(inner, true, inLink);
            pushLiteral(`<del>${innerRes.html}</del>`);
            pushPlain(innerRes.plain);
            INLINE_RESULT.html = savedHtml;
            INLINE_RESULT.plain = savedPlain;
          } else {
            pushLiteral(`<del>${parseInlineFast(inner, false, inLink)}</del>`);
          }
          i = closeIdx + count;
          textStart = i;
          continue;
        }
        failedTildeMask |= count;
      }
      i = runEnd;
      continue;
    }

    // Emphasis delimiters: * (42) or _ (95)
    if (c === 42 || c === 95) {
      // Fast SIMD check for long strings: if no right-flanking closer exists anywhere, skip all runs!
      if (len >= 64) {
        if (c === 42) {
          if (checkedAstCloser === 0) checkedAstCloser = HAS_CLOSER_AST_RE.test(src) ? 1 : -1;
          if (checkedAstCloser === -1) {
            while (i < len && src.charCodeAt(i) === 42) i += 1;
            continue;
          }
        } else {
          if (checkedUndCloser === 0) checkedUndCloser = HAS_CLOSER_UND_RE.test(src) ? 1 : -1;
          if (checkedUndCloser === -1) {
            while (i < len && src.charCodeAt(i) === 95) i += 1;
            continue;
          }
        }
      }

      let runEnd = i + 1;
      while (runEnd < len && src.charCodeAt(runEnd) === c) runEnd += 1;
      const count = runEnd - i;
      const prevCode = i > 0 ? src.charCodeAt(i - 1) : 0;
      const nextCode = runEnd < len ? src.charCodeAt(runEnd) : 0;
      const beforeIsWs = prevCode === 0 || isWsChar(prevCode);
      const afterIsWs = nextCode === 0 || isWsChar(nextCode);
      const beforeIsPunct = prevCode !== 0 && !beforeIsWs && isPunctCode(prevCode);
      const afterIsPunct = nextCode !== 0 && !afterIsWs && isPunctCode(nextCode);
      const leftFlanking = !afterIsWs && (!afterIsPunct || beforeIsWs || beforeIsPunct);
      const rightFlanking = !beforeIsWs && (!beforeIsPunct || afterIsWs || afterIsPunct);

      let canOpen;
      let canClose;
      if (c === 95) {
        canOpen = leftFlanking && (!rightFlanking || beforeIsPunct);
        canClose = rightFlanking && (!leftFlanking || afterIsPunct);
      } else {
        canOpen = leftFlanking;
        canClose = rightFlanking;
      }

      // Ultra-fast direct path for simple non-nested **bold** or *italic*
      if (segs === null && canOpen && !canClose && (count === 1 || count === 2)) {
        let j = runEnd;
        let simple = true;
        let closeStart = -1;
        let closeEnd = -1;
        while (j < len) {
          const cj = src.charCodeAt(j);
          if (cj === c) {
            let ce = j + 1;
            while (ce < len && src.charCodeAt(ce) === c) ce += 1;
            if (ce - j === count) {
              const pC = src.charCodeAt(j - 1);
              const nC = ce < len ? src.charCodeAt(ce) : 0;
              const pWs = isWsChar(pC);
              const nWs = nC === 0 || isWsChar(nC);
              const pPunct = !pWs && isPunctCode(pC);
              const nPunct = nC !== 0 && !nWs && isPunctCode(nC);
              const rFlank = !pWs && (!pPunct || nWs || nPunct);
              const lFlank = !nWs && (!nPunct || pWs || pPunct);
              const validClose = c === 95 ? (rFlank && (!lFlank || nPunct)) : rFlank;
              if (validClose && !lFlank) {
                closeStart = j;
                closeEnd = ce;
                break;
              }
            }
            simple = false;
            break;
          }
          if (cj < 128 && (INLINE_TRIGGER[cj] === 1 || cj === 58 || cj === 119 || cj === 87 || cj === 64)) {
            simple = false;
            break;
          }
          j += 1;
        }
        if (simple && closeStart > runEnd) {
          flushText(i);
          const inner = src.slice(runEnd, closeStart);
          if (count === 2) out += `<strong>${inner}</strong>`;
          else out += `<em>${inner}</em>`;
          if (extractPlain) plainOut += inner;
          i = closeEnd;
          textStart = i;
          continue;
        }
      }

      if (canOpen || canClose) {
        flushText(i);
        ensureDelimMode();
        if (canClose) hasAnyCloser = true;
        const segIdx = segs.length;
        segs.push(src.slice(i, runEnd));
        const plainIdx = plainParts ? plainParts.length : -1;
        if (plainParts) plainParts.push(src.slice(i, runEnd));
        dSegIdx.push(segIdx);
        dPlainIdx.push(plainIdx);
        dChar.push(c);
        dOrig.push(count);
        dCount.push(count);
        dFlags.push((canOpen ? 1 : 0) | (canClose ? 2 : 0));
        dOpenTags.push('');
        dCloseTags.push('');
        textStart = runEnd;
      }
      i = runEnd;
      continue;
    }

    i += 1;
  }

  if (segs === null && textStart === 0) {
    const html = plainSegDirty ? escapeMarkdownText(src) : src;
    if (extractPlain) {
      INLINE_RESULT.html = html;
      INLINE_RESULT.plain = src;
      return INLINE_RESULT;
    }
    return html;
  }

  flushText(len);

  if (segs === null) {
    if (extractPlain) {
      INLINE_RESULT.html = out;
      INLINE_RESULT.plain = plainOut;
      return INLINE_RESULT;
    }
    return out;
  }

  const numDelims = dSegIdx.length;
  if (hasAnyCloser && numDelims >= 2) {
    OPENERS_BOTTOM.fill(-1);
    const dPrev = new Int32Array(numDelims);
    const dNext = new Int32Array(numDelims);
    for (let k = 0; k < numDelims; k += 1) {
      dPrev[k] = k - 1;
      dNext[k] = k + 1 < numDelims ? k + 1 : -1;
    }
    const unlinkDelim = (idx) => {
      const p = dPrev[idx];
      const n = dNext[idx];
      if (p !== -1) dNext[p] = n;
      if (n !== -1) dPrev[n] = p;
      dPrev[idx] = -1;
      dNext[idx] = -1;
    };

    for (let ci = 0; ci < numDelims; ci += 1) {
      const cFlags = dFlags[ci];
      if ((cFlags & 2) === 0 || dCount[ci] === 0) continue;

      const cChar = dChar[ci];
      const cOrig = dOrig[ci];
      const cCanOpen = (cFlags & 1) !== 0;
      const bucket = (cChar === 42 ? 0 : 6) + (cCanOpen ? 3 : 0) + (cOrig % 3);
      const bottom = OPENERS_BOTTOM[bucket];

      let matchedAny = false;
      while (dCount[ci] > 0) {
        let oi = dPrev[ci];
        let found = -1;
        while (oi > bottom) {
          if (dCount[oi] > 0 && (dFlags[oi] & 1) !== 0 && dChar[oi] === cChar) {
            const oCanClose = (dFlags[oi] & 2) !== 0;
            const ruleOfThreeBlocks =
              (oCanClose || cCanOpen) &&
              (cOrig % 3 !== 0) &&
              ((dOrig[oi] + cOrig) % 3 === 0);
            if (!ruleOfThreeBlocks) {
              found = oi;
              break;
            }
          }
          oi = dPrev[oi];
        }

        if (found === -1) {
          if (!matchedAny) {
            OPENERS_BOTTOM[bucket] = ci - 1;
            if (!cCanOpen) {
              dFlags[ci] &= ~2;
              unlinkDelim(ci);
            }
          }
          break;
        }

        matchedAny = true;
        const use = (dCount[found] >= 2 && dCount[ci] >= 2) ? 2 : 1;
        dCount[found] -= use;
        dCount[ci] -= use;
        if (use === 2) {
          dOpenTags[found] = `<strong>${dOpenTags[found]}`;
          dCloseTags[ci] = `${dCloseTags[ci]}</strong>`;
        } else {
          dOpenTags[found] = `<em>${dOpenTags[found]}`;
          dCloseTags[ci] = `${dCloseTags[ci]}</em>`;
        }

        let mid = dNext[found];
        while (mid !== -1 && mid < ci) {
          const nextMid = dNext[mid];
          dFlags[mid] &= ~1;
          dPrev[mid] = -1;
          dNext[mid] = -1;
          mid = nextMid;
        }
        dNext[found] = ci;
        dPrev[ci] = found;

        if (dCount[found] === 0) unlinkDelim(found);
        if (dCount[ci] === 0) {
          unlinkDelim(ci);
          break;
        }
      }
    }

    for (let d = 0; d < numDelims; d += 1) {
      if (dOpenTags[d] || dCloseTags[d]) {
        const cnt = dCount[d];
        const rem = cnt > 0 ? (dChar[d] === 42 ? '*'.repeat(cnt) : '_'.repeat(cnt)) : '';
        segs[dSegIdx[d]] = `${dCloseTags[d]}${rem}${dOpenTags[d]}`;
        if (plainParts) plainParts[dPlainIdx[d]] = rem;
      }
    }
  }

  const html = segs.length === 1 ? segs[0] : segs.join('');
  if (extractPlain) {
    INLINE_RESULT.html = html;
    INLINE_RESULT.plain = plainParts.length === 1 ? plainParts[0] : plainParts.join('');
    return INLINE_RESULT;
  }
  return html;
}

// --- Fast block-level scanner ---

function isValidRefDefDestinationRest(rest) {
  const trimmed = rest.trim();
  if (!trimmed) return true; // Destination may follow on the next line
  if (trimmed.charCodeAt(0) === 60) {
    const gt = trimmed.indexOf('>');
    if (gt === -1) return false;
    const after = trimmed.slice(gt + 1).trim();
    if (!after) return true;
    const fc = after.charCodeAt(0);
    return fc === 34 || fc === 39 || fc === 40;
  }
  let i = 0;
  while (i < trimmed.length && !isSpaceOrTab(trimmed.charCodeAt(i))) i += 1;
  if (i === trimmed.length) return true;
  const after = trimmed.slice(i).trim();
  if (!after) return true;
  const fc = after.charCodeAt(0);
  return fc === 34 || fc === 39 || fc === 40;
}

function hasReferenceLinkDefs(src) {
  if (!src.includes(']:')) return false;
  const len = src.length;
  let pos = 0;
  let inFence = null;
  while (pos < len) {
    let lineEnd = src.indexOf('\n', pos);
    if (lineEnd === -1) lineEnd = len;
    const rawLineEnd = lineEnd > pos && src.charCodeAt(lineEnd - 1) === 13 ? lineEnd - 1 : lineEnd;
    let p = pos;
    let spaces = 0;
    while (p < rawLineEnd && src.charCodeAt(p) === 32 && spaces < 4) {
      p += 1;
      spaces += 1;
    }
    if (inFence) {
      if (spaces < 4 && isFenceClose(src, p, rawLineEnd, inFence.ch, inFence.fenceLen)) {
        inFence = null;
      }
      pos = lineEnd < len ? lineEnd + 1 : len;
      continue;
    }
    if (spaces < 4 && p < rawLineEnd) {
      const ch = src.charCodeAt(p);
      if (ch === 96 || ch === 126) {
        const fence = isFenceOpen(src, p, rawLineEnd);
        if (fence) {
          inFence = fence;
          pos = lineEnd < len ? lineEnd + 1 : len;
          continue;
        }
      }
      if (ch === 91) {
        const sep = src.indexOf(']:', p + 1);
        if (sep !== -1 && sep < rawLineEnd) {
          const after = sep + 2 < rawLineEnd ? src.charCodeAt(sep + 2) : 10;
          if (after === 32 || after === 9 || after === 10) {
            const rest = src.slice(sep + 2, rawLineEnd);
            if (isValidRefDefDestinationRest(rest)) {
              if (rest.trim().length > 0) return true;
              // Multiline definition: verify next line has a non-empty destination
              const nextStart = lineEnd < len ? lineEnd + 1 : len;
              if (nextStart < len) {
                let nextEnd = src.indexOf('\n', nextStart);
                if (nextEnd === -1) nextEnd = len;
                const nextLine = src.slice(nextStart, nextEnd).trim();
                if (nextLine.length > 0 && isValidRefDefDestinationRest(nextLine)) return true;
              }
            }
          }
        }
      }
    }
    pos = lineEnd < len ? lineEnd + 1 : len;
  }
  return false;
}

function isThematicBreakLine(src, p, lineEnd) {
  const ch = src.charCodeAt(p);
  if (ch !== 45 && ch !== 42 && ch !== 95) return false;
  let count = 0;
  for (let i = p; i < lineEnd; i += 1) {
    const c = src.charCodeAt(i);
    if (c === ch) count += 1;
    else if (c !== 32 && c !== 9) return false;
  }
  return count >= 3;
}

function getSetextHeadingDepth(src, p, lineEnd) {
  const ch = src.charCodeAt(p);
  if (ch !== 61 && ch !== 45) return 0;
  let i = p;
  while (i < lineEnd && src.charCodeAt(i) === ch) i += 1;
  while (i < lineEnd && isSpaceOrTab(src.charCodeAt(i))) i += 1;
  if (i !== lineEnd) return 0;
  return ch === 61 ? 1 : 2;
}

function isFenceOpen(src, p, lineEnd) {
  const ch = src.charCodeAt(p);
  if (ch !== 96 && ch !== 126) return null;
  let i = p;
  while (i < lineEnd && src.charCodeAt(i) === ch) i += 1;
  const fenceLen = i - p;
  if (fenceLen < 3) return null;
  const info = src.slice(i, lineEnd).trim();
  if (ch === 96 && info.includes('`')) return null;
  return { ch, fenceLen, info };
}

function isFenceClose(src, p, lineEnd, ch, minLen) {
  let i = p;
  while (i < lineEnd && src.charCodeAt(i) === ch) i += 1;
  if (i - p < minLen) return false;
  while (i < lineEnd && isSpaceOrTab(src.charCodeAt(i))) i += 1;
  return i === lineEnd;
}

function parseListMarker(src, p, lineEnd) {
  if (p >= lineEnd) return null;
  const c = src.charCodeAt(p);
  if (c === 45 || c === 42 || c === 43) {
    if (p + 1 === lineEnd || isSpaceOrTab(src.charCodeAt(p + 1))) {
      let contentStart = p + 1;
      if (contentStart < lineEnd && isSpaceOrTab(src.charCodeAt(contentStart))) contentStart += 1;
      return { ordered: false, marker: c, start: 1, contentStart };
    }
    return null;
  }
  if (c >= 48 && c <= 57) {
    let i = p;
    while (i < lineEnd && i - p < 9) {
      const d = src.charCodeAt(i);
      if (d >= 48 && d <= 57) i += 1;
      else break;
    }
    if (i < lineEnd && (src.charCodeAt(i) === 46 || src.charCodeAt(i) === 41)) {
      const sep = src.charCodeAt(i);
      if (i + 1 === lineEnd || isSpaceOrTab(src.charCodeAt(i + 1))) {
        const start = Number.parseInt(src.slice(p, i), 10);
        let contentStart = i + 1;
        if (contentStart < lineEnd && isSpaceOrTab(src.charCodeAt(contentStart))) contentStart += 1;
        return { ordered: true, marker: sep, start, contentStart };
      }
    }
  }
  return null;
}

function splitTableRow(line) {
  let s = line.trim();
  if (s.startsWith('|')) s = s.slice(1);
  if (s.endsWith('|')) {
    let bs = 0;
    for (let b = s.length - 2; b >= 0 && s.charCodeAt(b) === 92; b -= 1) bs += 1;
    if ((bs & 1) === 0) s = s.slice(0, -1);
  }
  const cells = [];
  let start = 0;
  let hasEscapedPipe = false;
  for (let i = 0; i < s.length; i += 1) {
    const c = s.charCodeAt(i);
    if (c === 92 && i + 1 < s.length) {
      if (s.charCodeAt(i + 1) === 124) hasEscapedPipe = true;
      i += 1;
      continue;
    }
    if (c === 124) {
      const cell = s.slice(start, i).trim();
      cells.push(hasEscapedPipe ? cell.replace(/\\\|/g, '|') : cell);
      start = i + 1;
      hasEscapedPipe = false;
    }
  }
  const lastCell = s.slice(start).trim();
  cells.push(hasEscapedPipe ? lastCell.replace(/\\\|/g, '|') : lastCell);
  return cells;
}

function parseTableDelimiterRow(line) {
  if (!line.includes('-') || (!line.includes('|') && !/^:?-{1,}:?$/.test(line.trim()))) return null;
  const cells = splitTableRow(line);
  if (cells.length === 0) return null;
  const aligns = new Array(cells.length);
  for (let i = 0; i < cells.length; i += 1) {
    const cell = cells[i];
    if (!/^:?-{1,}:?$/.test(cell)) return null;
    const left = cell.charCodeAt(0) === 58;
    const right = cell.charCodeAt(cell.length - 1) === 58;
    if (left && right) aligns[i] = 'center';
    else if (right) aligns[i] = 'right';
    else if (left) aligns[i] = 'left';
    else aligns[i] = null;
  }
  return aligns;
}

function isBlockStartLine(src, lineStart, lineEnd) {
  let p = lineStart;
  let spaces = 0;
  while (p < lineEnd && src.charCodeAt(p) === 32 && spaces < 4) {
    p += 1;
    spaces += 1;
  }
  if (p >= lineEnd || spaces >= 4) return false;
  const ch = src.charCodeAt(p);
  if (ch === 35) {
    let h = p;
    while (h < lineEnd && h - p < 6 && src.charCodeAt(h) === 35) h += 1;
    if (h === lineEnd || isSpaceOrTab(src.charCodeAt(h))) return true;
  }
  if (ch === 62) return true; // '>'
  if (isFenceOpen(src, p, lineEnd)) return true;
  if (isThematicBreakLine(src, p, lineEnd)) return true;
  const lm = parseListMarker(src, p, lineEnd);
  if (lm && (!lm.ordered || lm.start === 1)) return true;
  return false;
}

function assignMarkedHeadingIds(tokens, startLine, usedHeadingIds, smartHeadings, headingCounters) {
  let currentLine = startLine;

  function assignHeadingId(token, lineIndex) {
    if (token.type === 'heading' && !token.headingId) {
      token.headingId = allocateHeadingId(extractTokenText(token), lineIndex, usedHeadingIds, headingCounters);
    }
  }

  function processTokenList(list, baseLine) {
    for (let i = 0; i < list.length; i += 1) {
      const token = list[i];
      const line = baseLine !== undefined ? baseLine : currentLine;
      if (baseLine === undefined && token.raw) {
        currentLine += countNewlines(token.raw);
      }

      if (smartHeadings && token.type === 'paragraph' && baseLine === undefined) {
        if (token.text && !token.text.includes('\n') && !token.text.includes('\r') && isSmartHeading(token.text.trim())) {
          token.type = 'heading';
          token.depth = 2;
        }
      }

      assignHeadingId(token, line);

      if (token.tokens && token.type !== 'paragraph' && token.type !== 'heading') {
        processTokenList(token.tokens, line);
      }
      if (token.items) {
        for (let j = 0; j < token.items.length; j += 1) {
          const item = token.items[j];
          if (item.tokens) processTokenList(item.tokens, line);
        }
      }
    }
  }

  processTokenList(tokens);
}

function renderBlockWithMarked(blockSrc, startLine, usedHeadingIds, smartHeadings, headingCounters) {
  let tokens;
  try {
    tokens = defaultMarkedInstance.lexer(blockSrc);
  } finally {
    clearMarkedCache();
  }
  assignMarkedHeadingIds(tokens, startLine, usedHeadingIds, smartHeadings, headingCounters);
  return defaultMarkedInstance.parser(tokens);
}

function createFastBlockScanner(rawText, smartHeadings = true) {
  const normalized = rawText.includes('\r') ? rawText.replace(/\r\n?/g, '\n') : rawText;
  const len = normalized.length;
  const usedHeadingIds = new Set();
  const headingCounters = new Map();
  let pos = 0;
  let currentLine = 0;

  function findLineEnd(from) {
    const nl = normalized.indexOf('\n', from);
    return nl === -1 ? len : nl;
  }

  function nextBlockHtml() {
    while (pos < len) {
      const lineStart = pos;
      const lineEnd = findLineEnd(pos);
      let p = lineStart;
      let indent = 0;
      while (p < lineEnd && normalized.charCodeAt(p) === 32) {
        p += 1;
        indent += 1;
      }

      // Skip blank lines
      if (p === lineEnd) {
        pos = lineEnd < len ? lineEnd + 1 : len;
        currentLine += 1;
        continue;
      }
      // Also skip whitespace-only lines with tabs
      let nonWs = p;
      while (nonWs < lineEnd && isSpaceOrTab(normalized.charCodeAt(nonWs))) nonWs += 1;
      if (nonWs === lineEnd) {
        pos = lineEnd < len ? lineEnd + 1 : len;
        currentLine += 1;
        continue;
      }

      // Indented code block (4+ spaces or leading tab)
      if (indent >= 4 || normalized.charCodeAt(p) === 9) {
        const blockStart = lineStart;
        const blockLine = currentLine;
        let scanPos = lineEnd < len ? lineEnd + 1 : len;
        let scanLines = 1;
        while (scanPos < len) {
          const nextEnd = findLineEnd(scanPos);
          let sp = scanPos;
          let spCount = 0;
          while (sp < nextEnd && normalized.charCodeAt(sp) === 32 && spCount < 4) {
            sp += 1;
            spCount += 1;
          }
          const isBlank = sp === nextEnd || (normalized.slice(sp, nextEnd).trim().length === 0);
          if (spCount >= 4 || normalized.charCodeAt(sp) === 9 || isBlank) {
            scanPos = nextEnd < len ? nextEnd + 1 : len;
            scanLines += 1;
          } else {
            break;
          }
        }
        const blockSrc = normalized.slice(blockStart, scanPos);
        pos = scanPos;
        currentLine += scanLines;
        return renderBlockWithMarked(blockSrc, blockLine, usedHeadingIds, false, headingCounters);
      }

      const ch = normalized.charCodeAt(p);

      // 1. ATX Heading (# to ######)
      if (ch === 35) {
        let h = p;
        while (h < lineEnd && h - p < 6 && normalized.charCodeAt(h) === 35) h += 1;
        if (h === lineEnd || isSpaceOrTab(normalized.charCodeAt(h))) {
          const depth = h - p;
          let contentStart = h;
          while (contentStart < lineEnd && isSpaceOrTab(normalized.charCodeAt(contentStart))) contentStart += 1;
          let contentEnd = lineEnd;
          while (contentEnd > contentStart && isSpaceOrTab(normalized.charCodeAt(contentEnd - 1))) contentEnd -= 1;
          // Strip optional closing ### sequence per CommonMark
          let hashEnd = contentEnd;
          while (hashEnd > contentStart && normalized.charCodeAt(hashEnd - 1) === 35) hashEnd -= 1;
          if (hashEnd < contentEnd && (hashEnd === contentStart || isSpaceOrTab(normalized.charCodeAt(hashEnd - 1)))) {
            contentEnd = hashEnd;
            while (contentEnd > contentStart && isSpaceOrTab(normalized.charCodeAt(contentEnd - 1))) contentEnd -= 1;
          }
          const headingText = normalized.slice(contentStart, contentEnd);
          const { html: inlineHtml, plain } = parseInlineFast(headingText, true);
          const id = allocateHeadingId(plain, currentLine, usedHeadingIds, headingCounters);
          pos = lineEnd < len ? lineEnd + 1 : len;
          currentLine += 1;
          return `<h${depth} id="${id}">${inlineHtml}</h${depth}>\n`;
        }
      }

      // 2. Fenced Code Block (``` or ~~~)
      if (ch === 96 || ch === 126) {
        const fence = isFenceOpen(normalized, p, lineEnd);
        if (fence) {
          pos = lineEnd < len ? lineEnd + 1 : len;
          currentLine += 1;
          const codeLines = [];
          while (pos < len) {
            const cLineStart = pos;
            const cLineEnd = findLineEnd(pos);
            let cp = cLineStart;
            let cIndent = 0;
            while (cp < cLineEnd && normalized.charCodeAt(cp) === 32 && cIndent < 4) {
              cp += 1;
              cIndent += 1;
            }
            if (cIndent < 4 && isFenceClose(normalized, cp, cLineEnd, fence.ch, fence.fenceLen)) {
              pos = cLineEnd < len ? cLineEnd + 1 : len;
              currentLine += 1;
              break;
            }
            // Strip up to opening fence indentation
            let strip = 0;
            while (strip < indent && cLineStart + strip < cLineEnd && normalized.charCodeAt(cLineStart + strip) === 32) {
              strip += 1;
            }
            codeLines.push(normalized.slice(cLineStart + strip, cLineEnd));
            pos = cLineEnd < len ? cLineEnd + 1 : len;
            currentLine += 1;
          }
          const codeBody = codeLines.length ? `${codeLines.join('\n')}\n` : '\n';
          const langToken = fence.info ? fence.info.split(/\s+/)[0] : '';
          const classAttr = langToken ? ` class="language-${escapeCodeHtml(langToken)}"` : '';
          return `<pre><code${classAttr}>${escapeCodeHtml(codeBody)}</code></pre>\n`;
        }
      }

      // 3. Thematic break (---, ***, ___)
      if ((ch === 45 || ch === 42 || ch === 95) && isThematicBreakLine(normalized, p, lineEnd)) {
        pos = lineEnd < len ? lineEnd + 1 : len;
        currentLine += 1;
        return '<hr>\n';
      }

      // 4. Blockquote (>)
      if (ch === 62) {
        const blockStart = lineStart;
        const blockLine = currentLine;
        const innerLines = [];
        let needsMarked = false;
        let scanPos = lineStart;
        let scanLines = 0;
        while (scanPos < len) {
          const bEnd = findLineEnd(scanPos);
          let bp = scanPos;
          let bSpaces = 0;
          while (bp < bEnd && normalized.charCodeAt(bp) === 32 && bSpaces < 4) {
            bp += 1;
            bSpaces += 1;
          }
          if (bp === bEnd) break;
          if (bSpaces < 4 && normalized.charCodeAt(bp) === 62) {
            let contentStart = bp + 1;
            if (contentStart < bEnd && normalized.charCodeAt(contentStart) === 32) contentStart += 1;
            const innerLine = normalized.slice(contentStart, bEnd);
            if (!needsMarked && innerLine.length > 0) {
              let leadSpaces = 0;
              while (leadSpaces < innerLine.length && innerLine.charCodeAt(leadSpaces) === 32) {
                leadSpaces += 1;
              }
              if (leadSpaces >= 4 || (leadSpaces < innerLine.length && innerLine.charCodeAt(leadSpaces) === 9)) {
                needsMarked = true;
              } else if (leadSpaces < innerLine.length) {
                const c0 = innerLine.charCodeAt(leadSpaces);
                if (
                  c0 === 62 || c0 === 35 || c0 === 96 || c0 === 126 || c0 === 60 ||
                  isThematicBreakLine(innerLine, leadSpaces, innerLine.length) ||
                  getSetextHeadingDepth(innerLine, leadSpaces, innerLine.length) > 0 ||
                  innerLine.includes('|') ||
                  parseListMarker(innerLine, leadSpaces, innerLine.length)
                ) {
                  needsMarked = true;
                }
              }
            }
            if (innerLine.trim().length === 0) needsMarked = true;
            innerLines.push(innerLine);
            scanPos = bEnd < len ? bEnd + 1 : len;
            scanLines += 1;
            continue;
          }
          // Lazy continuation line if not starting another block
          if (!isBlockStartLine(normalized, scanPos, bEnd)) {
            innerLines.push(normalized.slice(bp, bEnd));
            scanPos = bEnd < len ? bEnd + 1 : len;
            scanLines += 1;
            continue;
          }
          break;
        }
        pos = scanPos;
        currentLine += scanLines;
        if (needsMarked) {
          return renderBlockWithMarked(normalized.slice(blockStart, scanPos), blockLine, usedHeadingIds, false, headingCounters);
        }
        return `<blockquote>\n<p>${parseInlineFast(innerLines.join('\n'))}</p>\n</blockquote>\n`;
      }

      // 5. List (unordered -, *, + or ordered 1., including nested tight lists)
      const listMarker = parseListMarker(normalized, p, lineEnd);
      if (listMarker) {
        const blockStart = lineStart;
        const blockLine = currentLine;
        const rootIndent = indent;
        let lastContentIndent = listMarker.contentStart - lineStart;
        const items = [];
        let scanPos = lineStart;
        let scanLines = 0;
        let complexList = false;
        let hasNested = false;

        while (scanPos < len) {
          const lEnd = findLineEnd(scanPos);
          let lp = scanPos;
          let lIndent = 0;
          while (lp < lEnd && normalized.charCodeAt(lp) === 32) {
            lp += 1;
            lIndent += 1;
          }
          if (lp === lEnd) {
            // Blank line: check if list continues (loose list or indented block)
            let peek = lEnd < len ? lEnd + 1 : len;
            while (peek < len) {
              const pEnd = findLineEnd(peek);
              let pp = peek;
              while (pp < pEnd && isSpaceOrTab(normalized.charCodeAt(pp))) pp += 1;
              if (pp < pEnd) break;
              peek = pEnd < len ? pEnd + 1 : len;
            }
            if (peek < len) {
              const pEnd = findLineEnd(peek);
              let pp = peek;
              let pIndent = 0;
              while (pp < pEnd && normalized.charCodeAt(pp) === 32) {
                pp += 1;
                pIndent += 1;
              }
              const nextMarker = pIndent < 4 ? parseListMarker(normalized, pp, pEnd) : null;
              if (pIndent >= 2 || (nextMarker && nextMarker.ordered === listMarker.ordered && nextMarker.marker === listMarker.marker)) {
                complexList = true;
                scanPos = lEnd < len ? lEnd + 1 : len;
                scanLines += 1;
                continue;
              }
            }
            break;
          }

          const curMarker = parseListMarker(normalized, lp, lEnd);
          if (lIndent >= rootIndent + 2) {
            if (curMarker && lIndent < lastContentIndent + 4 && !isThematicBreakLine(normalized, lp, lEnd)) {
              hasNested = true;
              lastContentIndent = curMarker.contentStart - scanPos;
              if (!complexList) {
                items.push({
                  indent: lIndent,
                  ordered: curMarker.ordered,
                  marker: curMarker.marker,
                  start: curMarker.start,
                  text: normalized.slice(curMarker.contentStart, lEnd)
                });
              }
              scanPos = lEnd < len ? lEnd + 1 : len;
              scanLines += 1;
              continue;
            }
            // Indented continuation or code block -> delegate list block to marked
            complexList = true;
            scanPos = lEnd < len ? lEnd + 1 : len;
            scanLines += 1;
            continue;
          }

          if (curMarker && curMarker.ordered === listMarker.ordered && curMarker.marker === listMarker.marker) {
            if (isThematicBreakLine(normalized, lp, lEnd)) break;
            lastContentIndent = curMarker.contentStart - scanPos;
            if (!complexList) {
              items.push({
                indent: lIndent,
                ordered: curMarker.ordered,
                marker: curMarker.marker,
                start: curMarker.start,
                text: normalized.slice(curMarker.contentStart, lEnd)
              });
            }
            scanPos = lEnd < len ? lEnd + 1 : len;
            scanLines += 1;
            continue;
          }

          if (curMarker || isBlockStartLine(normalized, scanPos, lEnd)) {
            break;
          }
          complexList = true;
          scanPos = lEnd < len ? lEnd + 1 : len;
          scanLines += 1;
        }

        pos = scanPos;
        currentLine += scanLines;

        if (complexList) {
          return renderBlockWithMarked(normalized.slice(blockStart, scanPos), blockLine, usedHeadingIds, false, headingCounters);
        }

        const renderItemBody = (itemText) => {
          if (
            itemText.length >= 4 &&
            itemText.charCodeAt(0) === 91 &&
            itemText.charCodeAt(2) === 93 &&
            itemText.charCodeAt(3) === 32 &&
            (itemText.charCodeAt(1) === 32 || itemText.charCodeAt(1) === 120 || itemText.charCodeAt(1) === 88)
          ) {
            const checked = itemText.charCodeAt(1) !== 32;
            const checkbox = `<input ${checked ? 'checked="" ' : ''}disabled="" type="checkbox"> `;
            return `${checkbox}${parseInlineFast(itemText.slice(4))}`;
          }
          return parseInlineFast(itemText);
        };

        if (!hasNested) {
          const tag = listMarker.ordered ? 'ol' : 'ul';
          const startAttr = listMarker.ordered && listMarker.start !== 1 ? ` start="${listMarker.start}"` : '';
          let body = '';
          for (let idx = 0; idx < items.length; idx += 1) {
            body += `<li>${renderItemBody(items[idx].text)}</li>`;
          }
          return `<${tag}${startAttr}>${body}</${tag}>\n`;
        }

        // Fast nested tight list emitter using an indent stack
        const rootTag = listMarker.ordered ? 'ol' : 'ul';
        const rootStart = listMarker.ordered && listMarker.start !== 1 ? ` start="${listMarker.start}"` : '';
        const stack = [{ indent: items[0].indent, tag: rootTag, ordered: listMarker.ordered, marker: listMarker.marker }];
        let out = `<${rootTag}${rootStart}><li>${renderItemBody(items[0].text)}`;
        for (let idx = 1; idx < items.length; idx += 1) {
          const item = items[idx];
          const top = stack[stack.length - 1];
          if (item.indent > top.indent) {
            const childTag = item.ordered ? 'ol' : 'ul';
            const childStart = item.ordered && item.start !== 1 ? ` start="${item.start}"` : '';
            stack.push({ indent: item.indent, tag: childTag, ordered: item.ordered, marker: item.marker });
            out += `<${childTag}${childStart}><li>${renderItemBody(item.text)}`;
          } else {
            while (stack.length > 1 && item.indent < stack[stack.length - 1].indent) {
              const closed = stack.pop();
              out += `</li></${closed.tag}>\n`;
            }
            const cur = stack[stack.length - 1];
            if (cur.ordered !== item.ordered || cur.marker !== item.marker) {
              const closed = stack.pop();
              const nextTag = item.ordered ? 'ol' : 'ul';
              const nextStart = item.ordered && item.start !== 1 ? ` start="${item.start}"` : '';
              stack.push({ indent: item.indent, tag: nextTag, ordered: item.ordered, marker: item.marker });
              out += `</li></${closed.tag}>\n<${nextTag}${nextStart}><li>${renderItemBody(item.text)}`;
            } else {
              out += `</li><li>${renderItemBody(item.text)}`;
            }
          }
        }
        while (stack.length > 0) {
          const closed = stack.pop();
          out += `</li></${closed.tag}>\n`;
        }
        return out;
      }

      // 6. Raw HTML Block starting with '<'
      if (ch === 60 && p + 1 < lineEnd) {
        const nextC = normalized.charCodeAt(p + 1);
        if (
          (nextC >= 65 && nextC <= 90) ||
          (nextC >= 97 && nextC <= 122) ||
          nextC === 47 || nextC === 33 || nextC === 63
        ) {
          const closeGt = normalized.indexOf('>', p + 1);
          const isHtmlBlockOpen = nextC === 33 || nextC === 63 || (closeGt !== -1 && closeGt < lineEnd);
          if (isHtmlBlockOpen) {
            const blockStart = lineStart;
            const blockLine = currentLine;
            let scanPos = lineEnd < len ? lineEnd + 1 : len;
            let scanLines = 1;
            while (scanPos < len) {
              const nEnd = findLineEnd(scanPos);
              if (normalized.slice(scanPos, nEnd).trim().length === 0) break;
              scanPos = nEnd < len ? nEnd + 1 : len;
              scanLines += 1;
            }
            pos = scanPos;
            currentLine += scanLines;
            return renderBlockWithMarked(normalized.slice(blockStart, scanPos), blockLine, usedHeadingIds, false, headingCounters);
          }
        }
      }

      // 7. GFM Table (header line + delimiter row on next line)
      const firstLine = normalized.slice(p, lineEnd);
      if (firstLine.includes('|') && lineEnd < len) {
        const nextStart = lineEnd + 1;
        const nextEnd = findLineEnd(nextStart);
        let np = nextStart;
        let nSpaces = 0;
        while (np < nextEnd && normalized.charCodeAt(np) === 32 && nSpaces < 4) {
          np += 1;
          nSpaces += 1;
        }
        if (nSpaces < 4 && np < nextEnd) {
          const aligns = parseTableDelimiterRow(normalized.slice(np, nextEnd));
          if (aligns) {
            const headerCells = splitTableRow(firstLine);
            if (headerCells.length === aligns.length) {
              let headerHtml = '<tr>\n';
              for (let c = 0; c < headerCells.length; c += 1) {
                const alignAttr = aligns[c] ? ` align="${aligns[c]}"` : '';
                headerHtml += `<th${alignAttr}>${parseInlineFast(headerCells[c])}</th>\n`;
              }
              headerHtml += '</tr>\n';

              let scanPos = nextEnd < len ? nextEnd + 1 : len;
              let scanLines = 2;
              let bodyHtml = '';
              while (scanPos < len) {
                const rEnd = findLineEnd(scanPos);
                const rLine = normalized.slice(scanPos, rEnd);
                if (!rLine.trim() || !rLine.includes('|') || isBlockStartLine(normalized, scanPos, rEnd)) break;
                const rowCells = splitTableRow(rLine);
                let rowHtml = '<tr>\n';
                for (let c = 0; c < aligns.length; c += 1) {
                  const alignAttr = aligns[c] ? ` align="${aligns[c]}"` : '';
                  const cellVal = c < rowCells.length ? rowCells[c] : '';
                  rowHtml += `<td${alignAttr}>${parseInlineFast(cellVal)}</td>\n`;
                }
                rowHtml += '</tr>\n';
                bodyHtml += rowHtml;
                scanPos = rEnd < len ? rEnd + 1 : len;
                scanLines += 1;
              }
              pos = scanPos;
              currentLine += scanLines;
              const tbody = bodyHtml ? `<tbody>${bodyHtml}</tbody>` : '';
              return `<div class="table-wrap"><table>\n<thead>\n${headerHtml}</thead>\n${tbody}</table></div>\n`;
            }
          }
        }
      }

      // 8. Paragraph, Setext Heading, or Smart Heading
      const paraLine = currentLine;
      let paraLines = null;
      let scanPos = lineEnd < len ? lineEnd + 1 : len;
      let scanLines = 1;
      let setextDepth = 0;

      while (scanPos < len) {
        const nEnd = findLineEnd(scanPos);
        let np = scanPos;
        let nSpaces = 0;
        while (np < nEnd && normalized.charCodeAt(np) === 32 && nSpaces < 4) {
          np += 1;
          nSpaces += 1;
        }
        // Blank line terminates paragraph
        if (np === nEnd) break;
        let nNonWs = np;
        while (nNonWs < nEnd && isSpaceOrTab(normalized.charCodeAt(nNonWs))) nNonWs += 1;
        if (nNonWs === nEnd) break;

        // Check Setext heading underline (=== or ---)
        if (nSpaces < 4) {
          const depth = getSetextHeadingDepth(normalized, np, nEnd);
          if (depth > 0) {
            setextDepth = depth;
            scanPos = nEnd < len ? nEnd + 1 : len;
            scanLines += 1;
            break;
          }
          if (isBlockStartLine(normalized, scanPos, nEnd)) break;
          // Check if this line starts a GFM table (header line with '|' + valid delimiter row next)
          if (nEnd < len) {
            const candidateHeader = normalized.slice(np, nEnd);
            if (candidateHeader.includes('|')) {
              const delimStart = nEnd + 1;
              const delimEnd = findLineEnd(delimStart);
              let dp = delimStart;
              let dSpaces = 0;
              while (dp < delimEnd && normalized.charCodeAt(dp) === 32 && dSpaces < 4) {
                dp += 1;
                dSpaces += 1;
              }
              if (dSpaces < 4 && dp < delimEnd) {
                const aligns = parseTableDelimiterRow(normalized.slice(dp, delimEnd));
                if (aligns && splitTableRow(candidateHeader).length === aligns.length) {
                  break;
                }
              }
            }
          }
        }
        if (paraLines === null) paraLines = [firstLine];
        paraLines.push(normalized.slice(np, nEnd));
        scanPos = nEnd < len ? nEnd + 1 : len;
        scanLines += 1;
      }

      pos = scanPos;
      currentLine += scanLines;

      if (setextDepth > 0) {
        const headingText = paraLines === null ? firstLine.trim() : paraLines.join('\n').trim();
        const { html: inlineHtml, plain } = parseInlineFast(headingText, true);
        const id = allocateHeadingId(plain, paraLine, usedHeadingIds, headingCounters);
        return `<h${setextDepth} id="${id}">${inlineHtml}</h${setextDepth}>\n`;
      }

      if (smartHeadings && paraLines === null) {
        const trimmed = firstLine.trim();
        if (isSmartHeading(trimmed)) {
          const { html: inlineHtml, plain } = parseInlineFast(trimmed, true);
          const id = allocateHeadingId(plain, paraLine, usedHeadingIds, headingCounters);
          return `<h2 id="${id}">${inlineHtml}</h2>\n`;
        }
      }

      const paraText = paraLines === null ? firstLine : paraLines.join('\n');
      return `<p>${parseInlineFast(paraText)}</p>\n`;
    }
    return null;
  }

  return {
    get done() {
      return pos >= len;
    },
    get offset() {
      return pos;
    },
    get source() {
      return normalized;
    },
    nextChunkHtml(targetChars) {
      if (pos >= len) return '';
      const startPos = pos;
      let out = '';
      while (pos < len) {
        const blockHtml = nextBlockHtml();
        if (blockHtml === null) break;
        out += blockHtml;
        if (pos - startPos >= targetChars) break;
      }
      return out;
    },
    renderAll() {
      let out = '';
      while (pos < len) {
        const blockHtml = nextBlockHtml();
        if (blockHtml === null) break;
        out += blockHtml;
      }
      return out;
    }
  };
}

export function createChunkedMarkdownStream(text, smartHeadings = true) {
  const str = String(text || '');
  if (!str) {
    return {
      isFallback: false,
      get done() { return true; },
      nextChunk() { return ''; }
    };
  }
  if (hasReferenceLinkDefs(str)) {
    let emitted = false;
    const renderer = createMarkdownRenderer(smartHeadings);
    return {
      isFallback: true,
      get done() { return emitted; },
      nextChunk() {
        if (emitted) return '';
        emitted = true;
        return renderer.render(str);
      }
    };
  }
  const scanner = createFastBlockScanner(str, smartHeadings);
  return {
    isFallback: false,
    get done() { return scanner.done; },
    nextChunk(targetChars = 24_000) {
      return scanner.nextChunkHtml(targetChars);
    }
  };
}

export function createMarkdownRenderer(smartHeadings = true) {
  const marked = defaultMarkedInstance;

  function tokenizeWithMarked(str) {
    let tokens;
    try {
      tokens = marked.lexer(str);
    } finally {
      clearMarkedCache();
    }
    const usedHeadingIds = new Set();
    const headingCounters = new Map();
    assignMarkedHeadingIds(tokens, 0, usedHeadingIds, smartHeadings, headingCounters);
    return tokens;
  }

  function tokenize(text) {
    const str = String(text || '');
    if (!str) {
      const empty = [];
      empty.links = {};
      return empty;
    }
    if (hasReferenceLinkDefs(str)) {
      return tokenizeWithMarked(str);
    }
    const scanner = createFastBlockScanner(str, smartHeadings);
    const tokens = [];
    tokens.links = {};
    while (!scanner.done) {
      const startOff = scanner.offset;
      const html = scanner.nextChunkHtml(1);
      if (html) {
        tokens.push({
          type: 'prerendered',
          raw: scanner.source.slice(startOff, scanner.offset),
          html
        });
      }
    }
    return tokens;
  }

  function renderTokens(tokensSlice, links) {
    if (!tokensSlice || !tokensSlice.length) return '';
    if (tokensSlice[0] && tokensSlice[0].type === 'prerendered') {
      let out = '';
      for (let i = 0; i < tokensSlice.length; i += 1) {
        out += tokensSlice[i].html;
      }
      return out;
    }
    if (links && !tokensSlice.links) {
      tokensSlice.links = links;
    }
    return marked.parser(tokensSlice);
  }

  function render(text) {
    const str = String(text || '');
    if (!str) return '';
    if (hasReferenceLinkDefs(str)) {
      const tokens = tokenizeWithMarked(str);
      return marked.parser(tokens);
    }
    return createFastBlockScanner(str, smartHeadings).renderAll();
  }

  return {
    marked,
    tokenize,
    renderTokens,
    render
  };
}

export function enforceExtractedTextLimit(text, context = 'document') {
  const value = typeof text === 'string' ? text : '';
  if (value.length > MAX_EXTRACTED_TEXT_CHARS) {
    throw new Error(`This ${context} contains too much extracted text for the browser reader. Limit is ${MAX_EXTRACTED_TEXT_CHARS.toLocaleString()} characters.`);
  }
  return value;
}

export function parseMarkdownToHtml(text, smartHeadings = true) {
  const str = String(text || '');
  if (!str) return '';
  if (hasReferenceLinkDefs(str)) {
    return createMarkdownRenderer(smartHeadings).render(str);
  }
  return createFastBlockScanner(str, smartHeadings).renderAll();
}
