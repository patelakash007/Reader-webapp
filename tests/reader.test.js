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

  // 1. Entry wiring & initial state
  assert(scriptSource.includes("import('./src/app.mjs')"));
  const initialContext = createAppContext({});
  assert.equal(initialContext.state.smartHeadings, true);
  assert.equal(initialContext.state.currentMode, 'light');
  console.log('✓ Entry wiring and initial state contract passed.');

  // 2. loadTextFlow validation, goBack memory cleanup, and no stray focus on hidden mobileFab
  const statuses = [];
  let fabFocused = false;
  let ttsStopped = false;
  const ctx = createAppContext({
    readerContent: { textContent: 'Hello world', classList: makeClassList(), style: {} },
    readerView: { classList: makeClassList() },
    inputView: { classList: makeClassList() },
    toolbar: { classList: makeClassList(), scrollTop: 0, removeAttribute() {} },
    mobileFab: { classList: makeClassList(), setAttribute() {}, focus() { fabFocused = true; } },
    pasteArea: { value: '' },
    progressBar: { style: { width: '65%' } }
  });
  const reader = createReader(ctx, {
    ui: {
      hideLoader() {},
      setContainerFocusable() {},
      clearStatus() {},
      showStatus(msg, type) { statuses.push({ msg, type }); }
    },
    tts: { stopTTS() { ttsStopped = true; }, invalidateTokenization() {} },
    getSettings: () => ({ resetSettingsSections() {} })
  });

  reader.loadTextFlow('   ');
  assert.equal(statuses.at(-1).type, 'error', 'Empty text must report an error status');

  reader.goBack();
  assert.equal(ctx.els.readerContent.textContent, '', 'goBack must clear rendered DOM');
  assert.equal(ctx.els.progressBar.style.width, '0%', 'goBack must reset progress bar');
  assert.equal(ttsStopped, true, 'goBack must stop TTS');
  assert.equal(fabFocused, false, 'goBack must not focus hidden mobileFab when sheet was closed');
  console.log('✓ Reader input guards and goBack cleanup passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
