'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

function makeClassList() {
  const set = new Set();
  return {
    add: (...c) => c.forEach(x => set.add(x)),
    remove: (...c) => c.forEach(x => set.delete(x)),
    toggle: (c, force) => (force === undefined ? (set.has(c) ? set.delete(c) : set.add(c)) : (force ? set.add(c) : set.delete(c))),
    contains: c => set.has(c),
    [Symbol.iterator]: () => set.values()
  };
}

(async () => {
  const presets = await import('../src/themes/presets.mjs');
  const { createAppContext } = await import('../src/core/state.mjs');
  const { createSettings } = await import('../src/settings/index.mjs');

  const themesCss = fs.readFileSync(path.join(__dirname, '../styles/themes.css'), 'utf8');

  // 1. 10 Light + 10 Dark presets locked to Ember typography + 0.50/0.30 texture
  assert.equal(presets.lightPresets.length, 10);
  assert.equal(presets.darkPresets.length, 10);
  assert.equal(presets.VALID_THEMES.size, 20);
  assert.deepEqual(
    presets.lightPresets.map(p => p.name),
    ['Linen', 'Atelier', 'Vellum', 'Broadsheet', 'Botanical', 'Saffron', 'Porcelain', 'Wisteria', 'Draft', 'Inkwell']
  );
  assert.deepEqual(
    presets.darkPresets.map(p => p.name),
    ['Ember', 'Obsidian', 'Espresso', 'Abyss', 'Canopy', 'Velvet', 'Terminal', 'Fjord', 'Mulberry', 'Beacon']
  );

  for (const preset of [...presets.lightPresets, ...presets.darkPresets]) {
    assert(presets.VALID_THEMES.has(preset.theme), `Unknown theme ${preset.theme}`);
    assert.equal(preset.font, 'editorial', `Preset ${preset.name} must lock Ember editorial serif`);
    assert.equal(preset.size, 'medium', `Preset ${preset.name} must lock Ember medium font size`);
    assert(themesCss.includes(`.theme-${preset.theme} {`), `styles/themes.css missing .theme-${preset.theme}`);
    assert(preset.swatch && preset.swatch.bg && preset.swatch.ink && preset.swatch.accent);
  }
  assert(/body::before\s*\{[^}]*opacity:\s*0\.50;/.test(themesCss), '0.50 light noise texture overlay must remain intact');
  assert(/opacity:\s*0\.30;/.test(themesCss), '0.30 dark noise texture overlay must remain intact');
  console.log('✓ 20 presets, Ember locked typography, and 0.50/0.30 texture verified.');

  // 2. Presets change colors only and preserve user-selected font size + cross-mode wrap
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

    const ctx = createAppContext({
      readerContent: { classList: readerContentClasses, style: readerStyle },
      lineHeightInput: { value: '1.8' },
      letterSpacingInput: { value: '-0.01' },
      marginInput: { value: '24' },
      lineHeightVal: { textContent: '' },
      letterSpacingVal: { textContent: '' },
      marginVal: { textContent: '' },
      presetTrack: { classList: makeClassList(), style: {}, querySelectorAll: () => [] },
      presetWindow: { getBoundingClientRect: () => ({ width: 300 }), setAttribute() {} },
      themeSettingsSummary: { textContent: '' }
    });

    const settings = createSettings(ctx, { onResetToolbarTimer: () => {} });
    settings.setMode('light', { presetIndex: 0, resetTimer: false });
    settings.resetTypography();

    settings.setSize('large');
    const fontBefore = docStyle['--body-font'];
    settings.setMode('dark', { presetIndex: 0, resetTimer: false }); // Ember

    assert(bodyClasses.contains('theme-ember'));
    assert(readerContentClasses.contains('fs-large'), 'Switching presets must preserve user-chosen font size');
    assert.equal(docStyle['--body-font'], fontBefore, 'Switching presets must keep Ember serif font');

    // Cross-mode wrap
    settings.setMode('light', { presetIndex: 0, resetTimer: false });
    settings.prevPreset();
    assert.equal(ctx.state.currentMode, 'dark');
    assert.equal(ctx.state.currentPresetIndex, presets.darkPresets.length - 1);
    settings.nextPreset();
    assert.equal(ctx.state.currentMode, 'light');
    assert.equal(ctx.state.currentPresetIndex, 0);
  } finally {
    global.window = originalWindow;
    global.document = originalDocument;
  }

  console.log('✓ Color-only preset switching, font preservation, and cross-mode wrap passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
