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
  const { createAppContext } = await import('../src/core/state.mjs');
  const { createSettings } = await import('../src/settings/index.mjs');
  const indexSource = fs.readFileSync(path.join(__dirname, '../index.html'), 'utf8');

  // 1. Range input defaults align with declared steps
  const rangeInputs = [...indexSource.matchAll(/<input\b[^>]*\btype="range"[^>]*>/g)];
  assert(rangeInputs.length > 0, 'Settings should declare range inputs');
  for (const [markup] of rangeInputs) {
    const attrs = Object.fromEntries([...markup.matchAll(/([\w-]+)="([^"]*)"/g)].map(([, n, v]) => [n, v]));
    const min = Number(attrs.min);
    const step = Number(attrs.step);
    const value = Number(attrs.value);
    assert(Number.isFinite(min) && Number.isFinite(step) && step > 0 && Number.isFinite(value));
    const offset = (value - min) / step;
    assert(Math.abs(offset - Math.round(offset)) < 1e-8, `Range default ${value} misaligned with step ${step}`);
  }
  console.log('✓ Range input defaults align with steps.');

  // 2. Exclusive 3-tab drawer switching, mobile margin cap honesty, letter spacing, and 1-tap Reset
  const originalWindow = global.window;
  const originalDocument = global.document;
  try {
    const panelsById = {};
    const sections = ['theme', 'text', 'listen'].map(name => {
      const panelId = `${name}Panel`;
      const panel = { hidden: name !== 'theme', attrs: {}, setAttribute(k, v) { this.attrs[k] = v; } };
      panelsById[panelId] = panel;
      const toggle = { attrs: { 'aria-controls': panelId }, getAttribute(k) { return this.attrs[k]; }, setAttribute(k, v) { this.attrs[k] = v; } };
      const section = {
        classList: makeClassList(),
        getAttribute: k => (k === 'data-settings-section' ? name : null),
        querySelector: sel => (sel === '.settings-section-toggle' ? toggle : panel)
      };
      if (name === 'theme') section.classList.add('is-open');
      return { name, section, toggle, panel };
    });

    global.window = { innerWidth: 390, addEventListener() {}, clearTimeout() {}, setTimeout: fn => { fn(); return 1; } };
    global.document = {
      body: { classList: makeClassList() },
      documentElement: { style: { setProperty() {} } },
      querySelector: () => null,
      getElementById: id => panelsById[id] || null
    };

    const readerClasses = makeClassList();
    const readerStyle = { setProperty() {}, removeProperty() {} };
    const lineHeightVal = { textContent: '' };
    const letterSpacingVal = { textContent: '' };
    const marginVal = { textContent: '' };
    const ctx = createAppContext({
      readerContent: { classList: readerClasses, style: readerStyle },
      lineHeightInput: { value: '2.2' },
      letterSpacingInput: { value: '0.05' },
      marginInput: { value: '48' },
      lineHeightVal,
      letterSpacingVal,
      marginVal,
      themeSettingsSummary: { textContent: '' },
      settingsSections: sections.map(s => s.section),
      settingsSectionToggles: sections.map(s => s.toggle)
    });

    const settings = createSettings(ctx, { onResetToolbarTimer: () => {} });
    settings.resetSettingsSections();
    assert.equal(sections[0].panel.hidden, false);
    assert.equal(sections[1].panel.hidden, true);
    assert.equal(sections[2].panel.hidden, true);

    // Switching tabs keeps only the selected tab open
    settings.toggleSettingsSection(sections[1].section);
    assert.equal(sections[0].panel.hidden, true);
    assert.equal(sections[1].panel.hidden, false);
    assert.equal(sections[2].panel.hidden, true);

    settings.toggleSettingsSection(sections[2].section);
    assert.equal(sections[0].panel.hidden, true);
    assert.equal(sections[1].panel.hidden, true);
    assert.equal(sections[2].panel.hidden, false);

    // Mobile margin readout must match the actual applied padding (capped at 48px on mobile)
    settings.updateMarginStyle(80);
    assert.equal(readerStyle.paddingLeft, '48px');
    assert.equal(marginVal.textContent, '48px');

    // Letter spacing formatting & 1-tap Reset
    settings.setLetterSpacing(0.05);
    assert.equal(letterSpacingVal.textContent, '0.05');
    settings.setSize('xl');
    settings.setLineHeight('2.3');
    settings.resetTypography();
    assert(readerClasses.contains('fs-medium'), 'Reset must restore medium size');
    assert.equal(lineHeightVal.textContent, '1.80');
    assert.equal(letterSpacingVal.textContent, '-0.01');
    assert.equal(marginVal.textContent, '24px');
  } finally {
    global.window = originalWindow;
    global.document = originalDocument;
  }

  console.log('✓ 3-tab drawer switching, honest mobile margin readout, and 1-tap Reset passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
