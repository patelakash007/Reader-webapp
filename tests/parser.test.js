'use strict';

const assert = require('node:assert/strict');

(async () => {
  const { isSmartHeading, normalizeSafeLinkHref, parseMarkdownToHtml } = await import('../src/parser/markdown.mjs');
  const { extractReadableFromHtml } = await import('../src/parser/html-import.mjs');
  const { decodeTextBuffer, enforceExtractedTextLimit, getExtension } = await import('../src/parser/text-decode.mjs');

  // 1. Safe Markdown rendering, tables, internal links, & XSS escaping
  const sampleMd = [
    '# Heading',
    '',
    'HELLO SECTION',
    '',
    'Paragraph with **bold**, *emphasis*, `code`, [ok](https://example.com), [jump](#heading-0), [mail](mailto:hi@example.com), [bad](javascript:alert(1)), [proto](//evil.example/x).',
    '',
    '<script>alert(1)</script>',
    '',
    '<img src=x onerror=alert(1)>',
    '',
    '![diagram](https://evil.example/pic.png)',
    '',
    '| Name | Role |',
    '| --- | --- |',
    '| Reader | Offline |',
    '',
    '```',
    '<script>literal</script>',
    '```',
    '',
    '- first item',
    '1. ordered item',
    '',
    '> quoted text'
  ].join('\n');

  const html = parseMarkdownToHtml(sampleMd);
  assert(html.includes('<h1 id="heading-0">Heading</h1>'));
  assert(html.includes('<h2 id="heading-2">HELLO SECTION</h2>'));
  assert(html.includes('<strong>bold</strong>'));
  assert(html.includes('<em>emphasis</em>'));
  assert(html.includes('<a href="https://example.com" target="_blank" rel="noopener noreferrer">ok</a>'));
  assert(html.includes('<a href="#heading-0">jump</a>'), 'Internal #anchor links should not open a new tab');
  assert(html.includes('<a href="mailto:hi@example.com">mail</a>'), 'mailto links should not open a new tab');
  assert(html.includes('<table>') && html.includes('<td>Offline</td>'), 'GFM tables must render');
  assert(!html.includes('<script>'));
  assert(html.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
  assert(!html.includes('<img'));
  assert(html.includes('&lt;img'));
  assert(!html.includes('javascript:'));
  assert(!html.includes('href="//evil.example'));
  assert(html.includes('[Image: diagram]'));
  assert(html.includes('<ol><li>ordered item</li></ol>'));

  // GFM task lists render safe disabled checkboxes (tight & loose) and escape raw HTML
  const taskHtml = parseMarkdownToHtml('- [x] Done task\n- [ ] Open task\n- [x] <script>alert(1)</script>');
  assert(taskHtml.includes('<li class="task-list-item"><input class="task-list-checkbox" type="checkbox" disabled checked> Done task</li>'));
  assert(taskHtml.includes('<li class="task-list-item"><input class="task-list-checkbox" type="checkbox" disabled> Open task</li>'));
  assert(taskHtml.includes('&lt;script&gt;alert(1)&lt;/script&gt;') && !taskHtml.includes('<script>'));
  const looseTaskHtml = parseMarkdownToHtml('- [x] First loose\n\n- [ ] Second loose');
  assert(looseTaskHtml.includes('<li class="task-list-item"><p><input class="task-list-checkbox" type="checkbox" disabled checked> First loose</p>'));

  // Link sanitization edge cases & smart heading false positives
  assert.equal(normalizeSafeLinkHref('javascript:alert(1)'), null);
  assert.equal(normalizeSafeLinkHref('data:text/html,<script>alert(1)</script>'), null);
  assert.equal(normalizeSafeLinkHref('vbscript:msgbox(1)'), null);
  assert.equal(normalizeSafeLinkHref('file:///etc/passwd'), null);
  assert.equal(normalizeSafeLinkHref('ftp://example.com/file'), null);
  assert.equal(normalizeSafeLinkHref('blob:https://example.com/1'), null);
  assert.equal(normalizeSafeLinkHref('java\tscript:alert(1)'), null);
  assert.equal(normalizeSafeLinkHref('//evil.example/x'), null);
  assert.equal(normalizeSafeLinkHref('/local/path'), '/local/path');
  assert.equal(normalizeSafeLinkHref('#sec-1'), '#sec-1');
  assert.equal(normalizeSafeLinkHref('https://example.com/My%20File.pdf'), 'https://example.com/My%20File.pdf');
  assert.equal(normalizeSafeLinkHref('https://en.wikipedia.org/wiki/Caf%C3%A9'), 'https://en.wikipedia.org/wiki/Caf%C3%A9');
  assert.equal(normalizeSafeLinkHref('https://example.com/My File.pdf'), 'https://example.com/My%20File.pdf');
  assert.equal(normalizeSafeLinkHref('https://example.com/a?x=1%262&y=3'), 'https://example.com/a?x=1%262&amp;y=3');
  assert(parseMarkdownToHtml('[pdf](https://example.com/My%20File.pdf)').includes('href="https://example.com/My%20File.pdf"'));
  assert.equal(isSmartHeading('CHAPTER ONE'), true);
  assert.equal(isSmartHeading('WARNING DO NOT TOUCH'), false);
  assert.equal(isSmartHeading('OK AND NO'), false);
  console.log('✓ Markdown rendering, tables, link sanitization, and smart headings passed.');

  // 2. HTML-to-Markdown import cleaner
  const extracted = extractReadableFromHtml(
    '<html><head><title>Tom &amp; Jerry&#39;s Essay</title><style>body{color:red}</style></head>'
    + '<body><nav>Menu</nav><script>alert(1)</script><format>Keep custom tag text</format><p>First paragraph.</p><ul><li>Item one</li></ul></body></html>'
  );
  assert(!extracted.includes('alert(1)'));
  assert(!extracted.includes('Menu'));
  assert(extracted.includes("# Tom & Jerry's Essay"), 'Fallback title must decode HTML entities');
  assert(extracted.includes('Keep custom tag text'), 'Fallback tag strip must not eat <format> via <form>');
  assert(extracted.includes('First paragraph.'));
  assert(extracted.includes('- Item one'));

  // Fallback entity decoder must decode in a single pass (no double-decoding &amp;lt; -> <)
  const singlePass = extractReadableFromHtml('<p>&amp;lt;script&amp;gt;alert(1)&amp;lt;/script&amp;gt;</p>');
  assert.equal(singlePass, '&lt;script&gt;alert(1)&lt;/script&gt;');

  // Deeply nested HTML lists via DOMParser must run in linear time, cap extreme depth,
  // use dynamic backtick fences/spans, and escape Markdown link characters
  const originalDOMParser = global.DOMParser;
  try {
    let visits = 0;
    const makeListTree = depth => {
      const textNode = { nodeType: 3, nodeValue: `Level ${depth}` };
      const li = { nodeType: 1, tagName: 'LI', childNodes: [textNode], children: [] };
      if (depth > 1) {
        const subUl = makeListTree(depth - 1);
        li.childNodes.push(subUl);
        li.children.push(subUl);
      }
      const ul = {
        nodeType: 1,
        tagName: 'UL',
        get childNodes() { visits += 1; return [li]; },
        children: [li]
      };
      return ul;
    };
    const rootUl = makeListTree(25);
    const fencedPre = { nodeType: 1, tagName: 'PRE', textContent: 'before\n```\ninside\n```' };
    const backtickCode = { nodeType: 1, tagName: 'CODE', textContent: '`x`' };
    const wikiLink = {
      nodeType: 1,
      tagName: 'A',
      getAttribute: attr => (attr === 'href' ? 'https://en.wikipedia.org/wiki/Foo_(bar)' : null),
      childNodes: [{ nodeType: 3, nodeValue: '[Read] Foo' }]
    };
    const spacedInline = {
      nodeType: 1,
      tagName: 'P',
      childNodes: [
        { nodeType: 1, tagName: 'STRONG', childNodes: [{ nodeType: 3, nodeValue: 'Hello ' }] },
        { nodeType: 3, nodeValue: 'world' }
      ]
    };
    // Pathologically deep 100-level nested divs must be bounded cleanly without stack overflow
    let deepDiv = { nodeType: 1, tagName: 'DIV', childNodes: [{ nodeType: 3, nodeValue: 'too-deep' }] };
    for (let i = 0; i < 100; i += 1) {
      deepDiv = { nodeType: 1, tagName: 'DIV', childNodes: [deepDiv] };
    }
    global.DOMParser = class {
      parseFromString() {
        return {
          title: '',
          body: {
            nodeType: 1,
            tagName: 'BODY',
            childNodes: [rootUl, fencedPre, backtickCode, wikiLink, spacedInline, deepDiv],
            children: [rootUl],
            querySelectorAll: () => [],
            querySelector: () => null
          }
        };
      }
    };
    const nestedMd = extractReadableFromHtml('<ul><li>deep</li></ul>');
    assert(nestedMd.includes('- Level 25') && nestedMd.includes('- Level 1'));
    assert.equal(visits, 0, 'ul/ol conversion must read children directly once without pre-walking childNodes');
    assert(nestedMd.includes('````\nbefore\n```\ninside\n```\n````'), '<pre> with triple backticks must use a 4-backtick fence');
    assert(nestedMd.includes('`` `x` ``'), '<code> with backticks must use longer delimiter and padding');
    assert(nestedMd.includes('[\\[Read\\] Foo](https://en.wikipedia.org/wiki/Foo_%28bar%29)'), '<a> must escape brackets and parentheses');
    assert(nestedMd.includes('**Hello** world'), 'Inline emphasis must preserve boundary whitespace outside markers');
    assert(!nestedMd.includes('too-deep'), 'Extreme DOM nesting beyond MAX_DOM_DEPTH must stop cleanly');
  } finally {
    global.DOMParser = originalDOMParser;
  }
  console.log('✓ HTML import cleaning passed.');

  // 3. Text decoding (UTF-8 BOM, UTF-16LE, UTF-16BE, Windows-1252) & limits
  assert.equal(decodeTextBuffer(new Uint8Array([0xEF, 0xBB, 0xBF, 0x48, 0x69])), 'Hi');
  assert.equal(decodeTextBuffer(new Uint8Array([0xFF, 0xFE, 0x48, 0x00, 0x69, 0x00])), 'Hi');
  assert.equal(decodeTextBuffer(new Uint8Array([0xFE, 0xFF, 0x00, 0x48, 0x00, 0x69])), 'Hi');
  assert.equal(decodeTextBuffer(new Uint8Array([0x93, 0x48, 0x69, 0x94])), '\u201CHi\u201D');
  assert.equal(getExtension('sample.MARKDOWN'), 'markdown');
  assert.equal(enforceExtractedTextLimit('valid text'), 'valid text');
  assert.throws(() => enforceExtractedTextLimit('x'.repeat(1_000_001)), /too much extracted text/);
  console.log('✓ Text decoding and size limit checks passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
