'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

(async () => {
  const rootDir = path.resolve(__dirname, '..');
  const parser = await import('../src/parser.mjs');
  const constants = await import('../src/constants.mjs');
  const { createAppContext } = await import('../src/context.mjs');
  const { createSettings } = await import('../src/settings.mjs');
  const { createReader } = await import('../src/reader.mjs');

  console.log('--- Running Core App & Privacy Guard Tests ---');

  // 1. Privacy & Independence guarantees (No storage writes, no third-party URLs, strict CSP)
  const indexHtml = fs.readFileSync(path.join(rootDir, 'index.html'), 'utf8');
  const styleCss = fs.readFileSync(path.join(rootDir, 'style.css'), 'utf8');
  const swJs = fs.readFileSync(path.join(rootDir, 'sw.js'), 'utf8');
  const srcDir = path.join(rootDir, 'src');
  const srcFiles = fs.readdirSync(srcDir).filter(f => f.endsWith('.mjs'));

  assert(indexHtml.includes('Content-Security-Policy'), 'index.html must include Content-Security-Policy');
  assert(indexHtml.includes("default-src 'self'"), 'CSP must restrict default-src to self');
  assert(!/cdn(js)?|unpkg|jsdelivr/i.test(indexHtml + styleCss + swJs), 'App must not reference external CDNs');

  srcFiles.forEach(file => {
    const content = fs.readFileSync(path.join(srcDir, file), 'utf8');
    assert(!/cdn(js)?|unpkg|jsdelivr/i.test(content), `${file} must not reference external CDNs`);
    assert(!/indexedDB|document\.cookie/i.test(content), `${file} must not use IndexedDB or cookies`);
    if (file !== 'storage.mjs') {
      assert(!/localStorage|sessionStorage/.test(content), `${file} must not access browser storage`);
    }
  });
  console.log('✓ 1. Zero storage, zero third-party CDNs, and strict CSP verified.');

  // 2. Markdown XSS & safe rendering
  const unsafeMd = [
    '<script>alert(1)</script>',
    '<img src=x onerror=alert(1)>',
    '[bad](javascript:alert(1))',
    '[proto](//evil.example/x)',
    '![diagram](https://evil.example/pic.png)',
    '[ok](https://example.com)'
  ].join('\n\n');
  const rendered = parser.parseMarkdownToHtml(unsafeMd);
  assert(!rendered.includes('<script>'), 'Raw script tags must be escaped');
  assert(rendered.includes('&lt;script&gt;'), 'Raw script tags must render as escaped text');
  assert(!rendered.includes('<img'), 'Raw and Markdown images must never emit <img> tags');
  assert(rendered.includes('&lt;img'), 'Raw HTML img tags must be escaped as literal text');
  assert(!rendered.includes('javascript:'), 'javascript: links must be blocked');
  assert(!rendered.includes('href="//evil.example'), 'Protocol-relative links must be blocked');
  assert(rendered.includes('[Image: diagram]'), 'Image alt text placeholder must be shown');
  assert(rendered.includes('href="https://example.com"'), 'Safe https links must remain clickable');
  console.log('✓ 2. Markdown XSS blocking and safe rendering verified.');

  // 3. Text decoding (UTF-8, BOM, Windows-1252)
  assert.equal(parser.decodeTextBuffer(new Uint8Array([0xEF, 0xBB, 0xBF, 0x48, 0x69])), 'Hi');
  assert.equal(parser.decodeTextBuffer(new Uint8Array([0xFF, 0xFE, 0x48, 0x00, 0x69, 0x00])), 'Hi');
  assert.equal(parser.decodeTextBuffer(new Uint8Array([0x93, 0x48, 0x69, 0x94])), '\u201CHi\u201D');
  console.log('✓ 3. Text encoding detection (UTF-8/BOM/1252) verified.');

  // 4. Presets change colors only — never override font style or user-selected size
  const makeClassList = () => {
    const set = new Set();
    return {
      add: (...c) => c.forEach(x => set.add(x)),
      remove: (...c) => c.forEach(x => set.delete(x)),
      toggle: (c, force) => (force === undefined ? (set.has(c) ? set.delete(c) : set.add(c)) : (force ? set.add(c) : set.delete(c))),
      contains: c => set.has(c),
      [Symbol.iterator]: () => set.values()
    };
  };

  const originalWindow = global.window;
  const originalDocument = global.document;
  try {
    const bodyClasses = makeClassList();
    const docStyle = {};
    global.window = {
      innerWidth: 390,
      matchMedia: () => ({ matches: true }),
      addEventListener() {},
      clearTimeout() {},
      setTimeout: fn => { fn(); return 1; },
      requestAnimationFrame: fn => fn()
    };
    global.document = {
      body: { classList: bodyClasses },
      documentElement: { style: { setProperty: (k, v) => { docStyle[k] = v; } } },
      querySelector: () => null,
      querySelectorAll: () => [],
      getElementById: () => null
    };

    const readerContentClasses = makeClassList();
    const readerStyle = {
      setProperty: (k, v) => { readerStyle[k] = v; },
      removeProperty: k => { delete readerStyle[k]; }
    };
    const lineHeightInput = { value: '1.8' };
    const letterSpacingInput = { value: '-0.01' };
    const marginInput = { value: '24' };
    const lineHeightVal = { textContent: '' };
    const letterSpacingVal = { textContent: '' };
    const marginVal = { textContent: '' };

    const sections = ['theme', 'text', 'listen'].map(name => {
      const panel = { hidden: name !== 'theme', attrs: {}, setAttribute(k, v) { this.attrs[k] = v; } };
      const toggle = { attrs: { 'aria-controls': `${name}Panel` }, getAttribute(k) { return this.attrs[k]; }, setAttribute(k, v) { this.attrs[k] = v; } };
      const section = {
        classList: makeClassList(),
        getAttribute: k => (k === 'data-settings-section' ? name : null),
        querySelector: sel => (sel === '.settings-section-toggle' ? toggle : panel)
      };
      if (name === 'theme') section.classList.add('is-open');
      return { name, section, toggle, panel };
    });

    const ctx = createAppContext({
      readerContent: { classList: readerContentClasses, style: readerStyle },
      lineHeightInput,
      letterSpacingInput,
      marginInput,
      lineHeightVal,
      letterSpacingVal,
      marginVal,
      presetTrack: { classList: makeClassList(), style: {}, querySelectorAll: () => [] },
      presetWindow: { getBoundingClientRect: () => ({ width: 300 }), setAttribute() {} },
      themeSettingsSummary: { textContent: '' },
      settingsSections: sections.map(s => s.section),
      settingsSectionToggles: sections.map(s => s.toggle)
    });

    const settings = createSettings(ctx, { ui: {}, onResetToolbarTimer: () => {}, isMobileSheetLayout: () => true });
    settings.setMode('light', { presetIndex: 0, resetTimer: false });
    settings.resetTypography();

    // User picks Large size and switches presets across Light & Dark
    settings.setSize('large');
    assert(readerContentClasses.contains('fs-large'), 'User should be able to set Large text size');
    const fontBefore = docStyle['--body-font'];

    settings.setMode('dark', { presetIndex: 0, resetTimer: false }); // Ember
    assert(bodyClasses.contains('theme-ember'), 'Ember dark theme class should apply');
    assert(readerContentClasses.contains('fs-large'), 'Switching presets must preserve user-chosen font size');
    assert.equal(docStyle['--body-font'], fontBefore, 'Switching presets must keep Ember editorial serif font');

    // Cross-mode wrap (Light 0 -> prev -> Dark 9 Beacon -> next -> Light 0 Linen)
    settings.setMode('light', { presetIndex: 0, resetTimer: false });
    settings.prevPreset();
    assert.equal(ctx.state.currentMode, 'dark');
    assert.equal(ctx.state.currentPresetIndex, constants.darkPresets.length - 1);
    settings.nextPreset();
    assert.equal(ctx.state.currentMode, 'light');
    assert.equal(ctx.state.currentPresetIndex, 0);

    // 1-tap Reset restores default medium size and spacing
    settings.resetTypography();
    assert(readerContentClasses.contains('fs-medium'), 'Reset must restore medium size');
    assert.equal(lineHeightVal.textContent, '1.80');
    assert.equal(marginVal.textContent, '24px');

    // Exclusive 3-tab switching
    settings.resetSettingsSections();
    assert.equal(sections[0].panel.hidden, false, 'Theme tab starts open');
    assert.equal(sections[1].panel.hidden, true, 'Text tab starts closed');
    assert.equal(sections[2].panel.hidden, true, 'Listen tab starts closed');

    // goBack frees reader DOM
    const backCtx = createAppContext({
      readerContent: { textContent: 'Hello', classList: makeClassList(), style: {} },
      readerView: { classList: makeClassList() },
      inputView: { classList: makeClassList() },
      pasteArea: { value: '' },
      progressBar: { style: {} }
    });
    const reader = createReader(backCtx, {
      ui: { hideLoader() {}, setContainerFocusable() {}, clearStatus() {}, showStatus() {} },
      parser,
      tts: { stopTTS() {}, invalidateTokenization() {} },
      getSettings: () => ({ resetSettingsSections() {} })
    });
    reader.goBack();
    assert.equal(backCtx.els.readerContent.textContent, '', 'goBack must clear rendered DOM from memory');
  } finally {
    global.window = originalWindow;
    global.document = originalDocument;
  }
  console.log('✓ 4. Preset color-only switching, size preservation, Reset, 3-tab state, and goBack cleanup verified.');

  console.log('ALL CORE APP & PRIVACY TESTS PASSED!');
})().catch(error => {
  console.error(error);
  process.exit(1);
});
