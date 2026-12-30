'use strict';

const assert = require('node:assert/strict');

(async () => {
  const { parseMarkdownToHtml } = await import('../src/parser/markdown.mjs');
  const { extractReadableFromHtml } = await import('../src/parser/html-import.mjs');
  const { decodeTextBuffer, enforceExtractedTextLimit, getExtension } = await import('../src/parser/text-decode.mjs');

  // 1. Safe Markdown rendering & XSS escaping
  const unsafeMd = [
    '# Heading',
    '',
    'HELLO SECTION',
    '',
    'Paragraph with **bold**, *emphasis*, `code`, [ok](https://example.com), [bad](javascript:alert(1)), [proto](//evil.example/x).',
    '',
    '<script>alert(1)</script>',
    '',
    '<img src=x onerror=alert(1)>',
    '',
    '![diagram](https://evil.example/pic.png)',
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

  const html = parseMarkdownToHtml(unsafeMd);
  assert(html.includes('<h1 id="heading-0">Heading</h1>'));
  assert(html.includes('<h2 id="heading-2">HELLO SECTION</h2>'));
  assert(html.includes('<strong>bold</strong>'));
  assert(html.includes('<em>emphasis</em>'));
  assert(html.includes('<a href="https://example.com" target="_blank" rel="noopener noreferrer">ok</a>'));
  assert(!html.includes('<script>'), 'Raw script tags must be escaped');
  assert(html.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
  assert(!html.includes('<img'), 'Raw and Markdown images must never emit <img> tags');
  assert(html.includes('&lt;img'));
  assert(!html.includes('javascript:'), 'javascript: links must be blocked');
  assert(!html.includes('href="//evil.example'), 'Protocol-relative links must be blocked');
  assert(html.includes('[Image: diagram]'));
  assert(html.includes('<ol><li>ordered item</li></ol>'));
  console.log('✓ Markdown rendering and XSS sanitization passed.');

  // 2. HTML-to-Markdown import cleaner
  const extracted = extractReadableFromHtml(
    '<html><head><title>My Essay</title><style>body{color:red}</style></head>'
    + '<body><nav>Menu</nav><script>alert(1)</script><h1>My Essay</h1><p>First paragraph.</p><ul><li>Item one</li></ul></body></html>'
  );
  assert(!extracted.includes('alert(1)'));
  assert(!extracted.includes('Menu'));
  assert(extracted.includes('First paragraph.'));
  assert(extracted.includes('- Item one'));
  console.log('✓ HTML import cleaning passed.');

  // 3. Text decoding & limits
  assert.equal(decodeTextBuffer(new Uint8Array([0xEF, 0xBB, 0xBF, 0x48, 0x69])), 'Hi');
  assert.equal(decodeTextBuffer(new Uint8Array([0xFF, 0xFE, 0x48, 0x00, 0x69, 0x00])), 'Hi');
  assert.equal(decodeTextBuffer(new Uint8Array([0x93, 0x48, 0x69, 0x94])), '\u201CHi\u201D');
  assert.equal(getExtension('sample.MARKDOWN'), 'markdown');
  assert.equal(enforceExtractedTextLimit('valid text'), 'valid text');
  assert.throws(() => enforceExtractedTextLimit('x'.repeat(1_000_001)), /too much extracted text/);
  console.log('✓ Text decoding and size limit checks passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
