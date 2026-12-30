import { createAudioBar } from './bar.mjs';
import { createTTSEngine } from './engine.mjs';
import { chunkText, deduplicateAndSortVoices, resolveVoiceIndex, tokenizeReaderDOM } from './core.mjs';

export { chunkText, deduplicateAndSortVoices, resolveVoiceIndex, tokenizeReaderDOM };

export function createTTS(context, { ui, onResetToolbarTimer } = {}) {
  let engine;
  let initialized = false;

  const bar = createAudioBar(context, {
    ui,
    onResetToolbarTimer,
    onToggle: () => engine.toggleTTS(),
    onStop: () => engine.stopTTS(),
    onRestart: () => {
      const session = engine.getSession();
      engine.restartFromWord(session.currentWordIndex >= 0 ? session.currentWordIndex : 0);
    }
  });

  engine = createTTSEngine(context, { ui, bar });

  function bindEvents() {
    if (initialized) return;
    initialized = true;
    bar.bindEvents();
    engine.bindLifecycleEvents();
  }

  return {
    bindEvents,
    cycleVoiceSpeed: bar.cycleVoiceSpeed,
    findWordIndexByChar: engine.findWordIndexByChar,
    getSession: engine.getSession,
    highlightAtIndex: engine.highlightAtIndex,
    initializeVoices: bar.initializeVoices,
    invalidateTokenization: engine.invalidateTokenization,
    pauseSpeech: engine.pauseSpeech,
    populateVoices: bar.populateVoices,
    restartFromWord: engine.restartFromWord,
    resumeSpeech: engine.resumeSpeech,
    setState: engine.setState,
    setVoiceSpeed: bar.setVoiceSpeed,
    startSpeech: engine.startSpeech,
    stopTTS: engine.stopTTS,
    syncSpeedChips: bar.syncSpeedChips,
    tokenize: engine.tokenize,
    tokenizeReaderDOM,
    toggleTTS: engine.toggleTTS
  };
}
