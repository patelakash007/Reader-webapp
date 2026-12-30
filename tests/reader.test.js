'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

function makeClassList() {
  const set = new Set();
  return {
    add: (...c) => c.forEach(x => set.add(x)),
    remove: (...c) => c.forEach(x => set.delete(x)),
    contains: c => set.has(c)
  };
}

(async () => {
  const { createAppContext } = await import('../src/core/state.mjs');
  const { createReader } = await import('../src/reader/index.mjs');
  const scriptSource = fs.readFileSync(path.join(__dirname, '../script.js'), 'utf8');

  // 1. Entry wiring and initial state contract
  assert(!scriptSource.includes('.substr('));
  assert(scriptSource.includes("import('./src/app.mjs')"));
  const initialContext = createAppContext({});
  assert.equal(initialContext.state.textSource, 'paste');
  assert.equal(initialContext.state.smartHeadings, true);
  console.log('✓ Entry wiring and initial state contract passed.');

  // 2. goBack clears rendered reader DOM from memory and resets progress bar
  const ctx = createAppContext({
    readerContent: { textContent: 'Hello world', classList: makeClassList(), style: {} },
    readerView: { classList: makeClassList() },
    inputView: { classList: makeClassList() },
    pasteArea: { value: '' },
    progressBar: { style: { width: '65%' } }
  });
  let ttsStopped = false;
  const reader = createReader(ctx, {
    ui: { hideLoader() {}, setContainerFocusable() {}, clearStatus() {}, showStatus() {} },
    tts: { stopTTS() { ttsStopped = true; }, invalidateTokenization() {} },
    getSettings: () => ({ resetSettingsSections() {} })
  });
  reader.goBack();
  assert.equal(ctx.els.readerContent.textContent, '', 'goBack must clear rendered DOM');
  assert.equal(ctx.els.progressBar.style.width, '0%', 'goBack must reset progress bar');
  assert.equal(ttsStopped, true, 'goBack must stop TTS');
  console.log('✓ Reader goBack cleanup passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
