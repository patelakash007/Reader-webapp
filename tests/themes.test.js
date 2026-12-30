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
  const readerCss = fs.readFileSync(path.join(__dirname, '../styles/reader.css'), 'utf8');
  const baseCss = fs.readFileSync(path.join(__dirname, '../styles/base.css'), 'utf8');
  const audioCss = fs.readFileSync(path.join(__dirname, '../styles/audio.css'), 'utf8');
  const indexHtml = fs.readFileSync(path.join(__dirname, '../index.html'), 'utf8');
  const manifest = JSON.parse(fs.readFileSync(path.join(__dirname, '../manifest.webmanifest'), 'utf8'));

  // 1. 10 Light + 10 Dark presets locked to Ember typography + 0.50/0.30 texture + selection contrast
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
    assert.equal(preset.font, 'editorial');
    assert.equal(preset.size, 'medium');
    assert.equal(preset.lineHeight, 1.8);
    assert.equal(preset.letterSpacing, -0.01);
    assert.equal(preset.margin, 24);
    assert.equal(preset.maxWidth, 680);
    assert(themesCss.includes(`.theme-${preset.theme} {`), `styles/themes.css missing .theme-${preset.theme}`);
    assert(preset.swatch && preset.swatch.bg && preset.swatch.ink && preset.swatch.accent);
  }

  assert(/body::before\s*\{[^}]*opacity:\s*0\.50;/.test(themesCss), '0.50 light noise texture overlay must remain intact');
  const darkTextureMatch = themesCss.match(/body:is\(([^)]+)\)::before\s*\{[^}]*opacity:\s*0\.30;/);
  assert(darkTextureMatch, 'Dark texture selector with 0.30 opacity must exist');
  for (const dark of presets.darkPresets) {
    assert(darkTextureMatch[1].includes(`.theme-${dark.theme}`), `Dark texture selector missing .theme-${dark.theme}`);
  }
  for (const light of presets.lightPresets) {
    assert(!darkTextureMatch[1].includes(`.theme-${light.theme}`), `Dark texture selector must not include light .theme-${light.theme}`);
  }
  assert(readerCss.includes('font-size-adjust: 0.528;'), 'Reader must lock font-size-adjust: 0.528');
  assert(baseCss.includes('::selection { background: var(--accent); color: var(--on-accent); }'), 'Selection must use --on-accent for dark-mode contrast');
  assert(baseCss.includes('color: var(--ui-error);'), 'Error status messages must use theme-aware --ui-error');
  assert(/\.update-banner\s*\{[^}]*top:\s*max\(/.test(baseCss), 'Update banner must sit at top to avoid overlapping bottom controls');
  assert(/\.audio-player-bar\s*\{[^}]*visibility:\s*hidden;/.test(audioCss), 'Inactive audio bar must be visibility: hidden to stay out of Tab order');
  assert(/\.audio-player-bar\.active\s*\{[^}]*visibility:\s*visible;/.test(audioCss), 'Active audio bar must restore visibility: visible');
  const metaThemeMatch = indexHtml.match(/<meta\s+name="theme-color"\s+content="(#[0-9a-fA-F]{6})"/);
  assert(metaThemeMatch && manifest.theme_color === metaThemeMatch[1], 'manifest.webmanifest theme_color must match index.html meta theme-color');

  // Automated WCAG AA contrast check across all 20 themes (including tinted color-mix surfaces)
  const hexToRgb = hex => {
    const clean = hex.replace('#', '');
    return [0, 2, 4].map(i => parseInt(clean.slice(i, i + 2), 16));
  };
  const mixHex = (c1, c2, weight1) => {
    const a = hexToRgb(c1);
    const b = hexToRgb(c2);
    return '#' + [0, 1, 2].map(i => Math.round(a[i] * weight1 + b[i] * (1 - weight1)).toString(16).padStart(2, '0')).join('');
  };
  const hexToLum = hex => {
    const channels = hexToRgb(hex).map(v => {
      const c = v / 255;
      return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2];
  };
  const contrast = (a, b) => {
    const [l1, l2] = [hexToLum(a), hexToLum(b)].sort((x, y) => y - x);
    return (l1 + 0.05) / (l2 + 0.05);
  };
  for (const preset of [...presets.lightPresets, ...presets.darkPresets]) {
    const rule = themesCss.match(new RegExp(`\\.theme-${preset.theme}\\s*\\{([^}]+)\\}`));
    assert(rule, `Missing CSS block for .theme-${preset.theme}`);
    const vars = Object.fromEntries([...rule[1].matchAll(/(--[\w-]+):\s*(#[0-9a-fA-F]{6})/g)].map(([, k, v]) => [k, v]));
    const errBg = mixHex(vars['--card'], vars['--ui-error'], 0.92);
    const posBg = mixHex(vars['--card'], vars['--ui-positive'], 0.92);
    const chipBg = mixHex(vars['--accent'], vars['--card'], 0.12);
    assert(contrast(vars['--text'], vars['--bg']) >= 7, `${preset.name}: body text contrast too low`);
    assert(contrast(vars['--text2'], vars['--bg']) >= 4.5, `${preset.name}: secondary text on bg contrast too low`);
    assert(contrast(vars['--text2'], vars['--card']) >= 4.5, `${preset.name}: secondary text on card contrast too low`);
    assert(contrast(vars['--on-accent'], vars['--accent']) >= 4.5, `${preset.name}: button/selection contrast too low`);
    assert(contrast(vars['--accent'], vars['--bg']) >= 4.5, `${preset.name}: accent-on-bg contrast too low`);
    assert(contrast(vars['--accent'], vars['--card']) >= 4.5, `${preset.name}: accent-on-card contrast too low`);
    assert(contrast(vars['--accent'], chipBg) >= 4.5, `${preset.name}: accent-on-chipBg contrast too low`);
    assert(contrast(vars['--ui-error'], errBg) >= 4.5, `${preset.name}: --ui-error on tinted banner contrast too low`);
    assert(contrast(vars['--ui-positive'], posBg) >= 4.5, `${preset.name}: --ui-positive on tinted banner contrast too low`);
    assert.equal(preset.swatch.accent.toLowerCase(), vars['--accent'].toLowerCase(), `${preset.name}: swatch accent must match CSS --accent`);
  }
  console.log('✓ 20 presets, Ember locked typography, 0.50/0.30 texture, and WCAG AA contrast verified.');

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
    settings.setMode('dark', { presetIndex: 0, resetTimer: false });

    assert(bodyClasses.contains('theme-ember'));
    assert(readerContentClasses.contains('fs-large'), 'Switching presets must preserve user-chosen font size');
    assert.equal(docStyle['--body-font'], fontBefore, 'Switching presets must keep Ember serif font');

    settings.setMode('light', { presetIndex: 0, resetTimer: false });
    settings.prevPreset();
    assert.equal(ctx.state.currentMode, 'dark');
    assert.equal(ctx.state.currentPresetIndex, presets.darkPresets.length - 1);
    settings.nextPreset();
    assert.equal(ctx.state.currentMode, 'light');
    assert.equal(ctx.state.currentPresetIndex, 0);

    // Swipe gestures must not hijack horizontal scrolling on Markdown tables
    const gestureListeners = {};
    const gestureArea = { addEventListener(type, fn) { gestureListeners[type] = fn; } };
    const { createPresetCarousel } = await import('../src/themes/carousel.mjs');
    let presetChanged = false;
    const carousel = createPresetCarousel(ctx, {
      getPresets: () => presets.lightPresets,
      applyPreset: () => { presetChanged = true; },
      setMode: () => { presetChanged = true; }
    });
    carousel.attachGestureArea(gestureArea);
    const tableCell = { nodeType: 1, closest: sel => sel.split(',').some(s => s.trim() === 'table') ? {} : null };
    gestureListeners.touchstart({ touches: [{ clientX: 250, clientY: 100 }], target: tableCell });
    gestureListeners.touchend({ changedTouches: [{ clientX: 50, clientY: 100 }], target: tableCell });
    assert.equal(presetChanged, false, 'Horizontal swipe inside a <table> must not switch theme presets');
  } finally {
    global.window = originalWindow;
    global.document = originalDocument;
  }

  console.log('✓ Color-only preset switching, font preservation, and cross-mode wrap passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
