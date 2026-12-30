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

  // 2. loadTextFlow validation, goBack memory cleanup, focus restoration, desktop toolbar reachability, resize reconciliation, and lazy tokenization
  const originalWindow = global.window;
  const originalDocument = global.document;
  try {
    let isMobileViewport = false;
    let nextTimerId = 100;
    const scheduledTimers = [];
    const clearedTimers = [];
    const docListeners = {};
    const toolbarListeners = {};
    const windowListeners = {};
    global.window = {
      innerWidth: 1024,
      matchMedia: () => ({ matches: isMobileViewport }),
      addEventListener(type, fn) { windowListeners[type] = fn; },
      clearTimeout(id) { clearedTimers.push(id); },
      setTimeout(fn, delay = 0) {
        const id = nextTimerId++;
        scheduledTimers.push({ id, fn, delay });
        return id;
      },
      scrollTo() {}
    };
    global.document = {
      activeElement: null,
      body: { classList: makeClassList() },
      contains: () => true,
      addEventListener(type, fn) { docListeners[type] = fn; }
    };

    const statuses = [];
    const focusableCalls = [];
    let fabFocused = false;
    let pasteAreaFocused = false;
    let ttsStopped = false;
    let tokenizeCalls = 0;
    const toolbarAttrs = {};
    const toolbar = {
      classList: makeClassList(),
      scrollTop: 0,
      contains: () => false,
      setAttribute(k, v) { toolbarAttrs[k] = v; },
      removeAttribute(k) { delete toolbarAttrs[k]; },
      querySelectorAll: () => [],
      addEventListener(type, fn) { toolbarListeners[type] = fn; },
      removeEventListener(type) { delete toolbarListeners[type]; }
    };
    const ctx = createAppContext({
      readerContent: {
        textContent: 'Hello world',
        classList: makeClassList(),
        style: {},
        insertAdjacentHTML(_pos, html) { this.textContent += html; },
        addEventListener() {}
      },
      readerView: { classList: makeClassList() },
      inputView: { classList: makeClassList() },
      toolbar,
      mobileFab: { classList: makeClassList(), setAttribute() {}, focus() { fabFocused = true; }, addEventListener() {} },
      pasteArea: { value: '', focus() { pasteAreaFocused = true; }, addEventListener() {} },
      progressBar: { style: { width: '65%' } },
      marginInput: { value: '24' }
    });
    const reader = createReader(ctx, {
      ui: {
        showLoader() {},
        hideLoader() {},
        setContainerFocusable(_el, enabled) { focusableCalls.push(enabled); },
        clearStatus() {},
        showStatus(msg, type) { statuses.push({ msg, type }); }
      },
      tts: {
        stopTTS() { ttsStopped = true; },
        invalidateTokenization() {},
        tokenize() { tokenizeCalls += 1; }
      },
      getSettings: () => ({
        resetSettingsSections() {},
        applyTextColor() {},
        updateMarginStyle() {}
      })
    });
    reader.bindEvents();

    reader.loadTextFlow('   ');
    assert.equal(statuses.at(-1).type, 'error', 'Empty text must report an error status');

    // Desktop auto-hide must keep toolbar controls focusable and reveal on focusin & top-edge mousemove
    reader.enterReader();
    focusableCalls.length = 0;
    const hideTimer = scheduledTimers.find(t => t.delay === 3500);
    assert(hideTimer && typeof hideTimer.fn === 'function', 'Desktop enterReader must schedule 3500ms auto-hide timer');
    hideTimer.fn();
    assert.equal(toolbar.classList.contains('hidden-bar'), true, 'Desktop toolbar hides after timer');
    assert.equal(focusableCalls.includes(false), false, 'Desktop auto-hide must NOT set tabindex=-1 on toolbar controls');

    toolbarListeners.focusin();
    assert.equal(toolbar.classList.contains('hidden-bar'), false, 'Toolbar focusin must reveal auto-hidden desktop toolbar');

    toolbar.classList.add('hidden-bar');
    docListeners.mousemove({ clientY: 40 });
    assert.equal(toolbar.classList.contains('hidden-bar'), false, 'Top-edge mousemove must reveal auto-hidden desktop toolbar');

    // Resizing from expanded mobile sheet to desktop must clean up modal state & restore focusability
    isMobileViewport = true;
    reader.expandMobileSheet();
    assert.equal(toolbar.classList.contains('expanded'), true);
    assert.equal(toolbarAttrs.role, 'dialog');
    isMobileViewport = false;
    focusableCalls.length = 0;
    reader.updateMarginOnResize();
    assert.equal(toolbar.classList.contains('expanded'), false, 'Resize to desktop must collapse mobile sheet');
    assert.equal(toolbarAttrs.role, undefined, 'Resize to desktop must clear dialog role');
    assert.equal(focusableCalls.at(-1), true, 'Resize to desktop must restore toolbar focusability');

    // goBack clears timer, DOM, TTS, and focuses pasteArea (not hidden mobileFab)
    const activeTimerId = ctx.state.toolbarTimer;
    clearedTimers.length = 0;
    reader.goBack();
    assert.equal(ctx.els.readerContent.textContent, '', 'goBack must clear rendered DOM');
    assert.equal(ctx.els.progressBar.style.width, '0%', 'goBack must reset progress bar');
    assert.equal(ttsStopped, true, 'goBack must stop TTS');
    assert(clearedTimers.includes(activeTimerId), 'goBack must clear active toolbarTimer');
    assert.equal(fabFocused, false, 'goBack must not focus hidden mobileFab when sheet was closed');
    assert.equal(pasteAreaFocused, true, 'goBack must restore focus to pasteArea');

    // Lazy TTS tokenization: small docs tokenize eagerly, large docs (> 30k chars) defer tokenization
    const { EAGER_TOKENIZE_MAX_CHARS } = await import('../src/reader/renderer.mjs');
    const origSetTimeout = global.setTimeout;
    global.setTimeout = fn => { fn(); return 1; };
    try {
      tokenizeCalls = 0;
      reader.renderTextAsync('Short paragraph for quick read.', null, { suppressLoader: true });
      assert.equal(tokenizeCalls, 1, 'Small documents should tokenize eagerly');

      tokenizeCalls = 0;
      reader.renderTextAsync('word '.repeat(Math.ceil((EAGER_TOKENIZE_MAX_CHARS + 500) / 5)), null, { suppressLoader: true });
      assert.equal(tokenizeCalls, 0, 'Large documents must defer TTS tokenization to avoid blocking main thread');
    } finally {
      global.setTimeout = origSetTimeout;
    }
  } finally {
    global.window = originalWindow;
    global.document = originalDocument;
  }
  console.log('✓ Reader input guards, toolbar accessibility, resize reconciliation, lazy TTS tokenization, and goBack cleanup passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
