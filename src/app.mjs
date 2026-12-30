import { collectElements } from './core/dom.mjs';
import { createAppContext } from './core/state.mjs';
import { cleanupLegacyBrowserStorage } from './core/storage.mjs';
import { createUI } from './core/ui.mjs';
import { createPwaController } from './pwa/index.mjs';
import { createReader } from './reader/index.mjs';
import { createSettings } from './settings/index.mjs';
import { createTTS } from './tts/index.mjs';

let initialized = false;

export function init(documentObject = document) {
  if (initialized) return;
  initialized = true;

  const els = collectElements(documentObject);
  const context = createAppContext(els);
  const ui = createUI(context);

  let reader;
  const onResetToolbarTimer = () => reader && reader.resetToolbarTimer();
  const tts = createTTS(context, { ui, onResetToolbarTimer });
  const settings = createSettings(context, { onResetToolbarTimer });
  reader = createReader(context, {
    getSettings: () => settings,
    tts,
    ui
  });
  const pwa = createPwaController(context, { ui, reader });

  cleanupLegacyBrowserStorage();
  pwa.registerServiceWorker();
  settings.bindEvents();
  reader.bindEvents();
  pwa.bindEvents();
  tts.bindEvents();

  settings.resetSettingsSections();
  settings.setMode('light', { presetIndex: 0, resetTimer: false });
  settings.resetTypography({ resetTimer: false });
  reader.toggleClearBtn();
  if (els.toolbar) ui.setContainerFocusable(els.toolbar, false);

  tts.setVoiceSpeed(1.0);
  tts.initializeVoices();
  pwa.consumeSharedLaunch();
}
