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
  const tts = createTTS(context, { ui });

  let reader;
  const settings = createSettings(context, {
    onResetToolbarTimer: () => reader && reader.resetToolbarTimer()
  });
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
  context.state.smartHeadings = true;
  settings.setMode('light', { presetIndex: 0, resetTimer: false });
  settings.resetTypography();
  reader.toggleClearBtn();
  if (els.toolbar) ui.setContainerFocusable(els.toolbar, false);

  const defaultVoiceRate = 1.0;
  if (els.voiceRateInput) els.voiceRateInput.value = defaultVoiceRate;
  if (els.voiceRateVal) els.voiceRateVal.textContent = `${defaultVoiceRate.toFixed(1)}x`;
  if (els.audioSpeedBtn) els.audioSpeedBtn.textContent = `${defaultVoiceRate.toFixed(1)}x`;
  settings.syncSpeedChips(defaultVoiceRate);

  tts.initializeVoices();
  pwa.consumeSharedLaunch();
  return { context, pwa, reader, settings, tts, ui };
}
