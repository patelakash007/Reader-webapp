const STRIP_HTML_SELECTORS = 'script, style, noscript, template, svg, iframe, object, embed, nav, header, footer, aside, form, button';
const MAX_DOM_DEPTH = 64;

function collapseInlineWhitespace(text) {
  return String(text || '').replace(/\s+/g, ' ');
}

const BASIC_HTML_ENTITIES = {
  '&nbsp;': ' ',
  '&amp;': '&',
  '&lt;': '<',
  '&gt;': '>',
  '&quot;': '"',
  '&#39;': "'",
  '&#039;': "'",
  '&#x27;': "'"
};

function decodeBasicHtmlEntities(text) {
  return String(text || '').replace(
    /&(?:nbsp|amp|lt|gt|quot|#0?39|#x27);/gi,
    entity => BASIC_HTML_ENTITIES[entity.toLowerCase()] || entity
  );
}

function wrapInlineEmphasis(childrenText, marker) {
  const match = String(childrenText || '').match(/^(\s*)([\s\S]*?)(\s*)$/);
  if (!match || !match[2]) return String(childrenText || '');
  return `${match[1]}${marker}${match[2]}${marker}${match[3]}`;
}

function longestBacktickRun(text) {
  let max = 0;
  let current = 0;
  for (let i = 0; i < text.length; i += 1) {
    if (text.charCodeAt(i) === 96) {
      current += 1;
      if (current > max) max = current;
    } else {
      current = 0;
    }
  }
  return max;
}

function sanitizeSafeHtmlHref(rawHref) {
  const href = String(rawHref || '').trim();
  if (!href) return '';
  if (!/^(https?:|mailto:)/i.test(href)) return '';
  return href
    .replace(/\s+/g, '%20')
    .replace(/\(/g, '%28')
    .replace(/\)/g, '%29')
    .replace(/</g, '%3C')
    .replace(/>/g, '%3E');
}

function escapeMarkdownLinkLabel(label) {
  return String(label || '').replace(/([[\]\\])/g, '\\$1');
}

function convertDomNodeToMarkdown(node, listDepth = 0, domDepth = 0) {
  if (!node || domDepth > MAX_DOM_DEPTH) return '';
  if (node.nodeType === 3) return collapseInlineWhitespace(node.nodeValue || '');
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
    if (!codeText) return '';
    const fence = '`'.repeat(Math.max(3, longestBacktickRun(codeText) + 1));
    return `\n\n${fence}\n${codeText}\n${fence}\n\n`;
  }
  if (tag === 'code') {
    const inlineCode = (node.textContent || '').replace(/\r\n?/g, ' ').trim();
    if (!inlineCode) return '';
    const ticks = '`'.repeat(longestBacktickRun(inlineCode) + 1);
    const padded = /^`|`$/.test(inlineCode) ? ` ${inlineCode} ` : inlineCode;
    return `${ticks}${padded}${ticks}`;
  }
  if (tag === 'ul' || tag === 'ol') {
    const items = Array.from(node.children || []).filter(child => String(child.tagName || '').toLowerCase() === 'li');
    const indent = '  '.repeat(Math.max(0, listDepth));
    const rendered = items.map((item, idx) => {
      const marker = tag === 'ol' ? `${idx + 1}. ` : '- ';
      const itemBody = Array.from(item.childNodes || [])
        .map(child => convertDomNodeToMarkdown(child, listDepth + 1, domDepth + 1))
        .join('')
        .trim()
        .replace(/\n{2,}/g, '\n');
      return itemBody ? `${indent}${marker}${itemBody}` : '';
    }).filter(Boolean);
    return rendered.length ? `\n\n${rendered.join('\n')}\n\n` : '';
  }

  const childrenText = Array.from(node.childNodes || [])
    .map(child => convertDomNodeToMarkdown(child, listDepth, domDepth + 1))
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
    return wrapInlineEmphasis(childrenText, '**');
  }
  if (tag === 'em' || tag === 'i') {
    return wrapInlineEmphasis(childrenText, '*');
  }
  if (tag === 'a') {
    const label = childrenText.trim();
    const href = sanitizeSafeHtmlHref(node.getAttribute ? node.getAttribute('href') : '');
    if (!label) return href || '';
    return href ? `[${escapeMarkdownLinkLabel(label)}](${href})` : label;
  }
  if (tag === 'blockquote') {
    const quote = childrenText.trim();
    if (!quote) return '';
    const lines = quote.split('\n').map(line => `> ${line}`).join('\n');
    return `\n\n${lines}\n\n`;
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

  // Fallback for non-DOM environments (Node unit tests)
  const titleMatch = raw.match(/<title\b[^>]*>([\s\S]*?)<\/title>/i);
  const title = titleMatch ? decodeBasicHtmlEntities(collapseInlineWhitespace(titleMatch[1])).trim() : '';
  const stripped = decodeBasicHtmlEntities(
    raw
      .replace(/<(title|script|style|noscript|template|svg|iframe|object|embed|nav|header|footer|aside|form|button)\b[^>]*>[\s\S]*?<\/\1>/gi, ' ')
      .replace(/<h([1-6])\b[^>]*>([\s\S]*?)<\/h\1>/gi, (_m, lvl, inner) => `\n\n${'#'.repeat(Number(lvl))} ${collapseInlineWhitespace(inner).trim()}\n\n`)
      .replace(/<li\b[^>]*>([\s\S]*?)<\/li>/gi, (_m, inner) => `\n- ${collapseInlineWhitespace(inner).trim()}`)
      .replace(/<br\s*\/?>/gi, '\n')
      .replace(/<\/(p|div|section|article|blockquote|tr)>/gi, '\n\n')
      .replace(/<[^>]+>/g, '')
  )
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();

  if (title && !stripped.toLowerCase().includes(title.toLowerCase())) {
    return stripped ? `# ${title}\n\n${stripped}` : `# ${title}`;
  }
  return stripped;
}
