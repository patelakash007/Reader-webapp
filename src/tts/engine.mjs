import { clampNumber } from '../core/utils.mjs';
import {
  BOUNDARY_FALLBACK_MS,
  KEEP_ALIVE_MS,
  PAGEHIDE_CANCEL_TIMEOUT,
  STATE_IDLE,
  STATE_PAUSED,
  STATE_PLAYING,
  WORDS_PER_MIN,
  chunkText,
  tokenizeReaderDOM
} from './core.mjs';

export function createTTSEngine(context, { ui, bar }) {
  const { els, runtime } = context;
  const session = runtime.tts;

  function clearHighlight() {
    if (session.currentWordIndex >= 0 && session.wordSpans[session.currentWordIndex]) {
      session.wordSpans[session.currentWordIndex].classList.remove('active');
    }
    if (els.readerContent) {
      els.readerContent.querySelectorAll('.tts-word.active').forEach(span => span.classList.remove('active'));
    }
    session.currentWordIndex = -1;
  }

  function findWordIndexByChar(absIndex) {
    const meta = session.wordMeta;
    if (!meta.length || absIndex < meta[0].start) return -1;
    let low = 0;
    let high = meta.length - 1;
    let best = -1;
    while (low <= high) {
      const mid = (low + high) >> 1;
      const m = meta[mid];
      if (m.start <= absIndex) {
        if (absIndex < m.end) return mid;
        best = mid;
        low = mid + 1;
      } else {
        high = mid - 1;
      }
    }
    return best;
  }

  function findFirstWordEndingAfter(charOffset) {
    const meta = session.wordMeta;
    if (!meta.length) return -1;
    let low = 0;
    let high = meta.length - 1;
    let best = -1;
    while (low <= high) {
      const mid = (low + high) >> 1;
      if (meta[mid].end > charOffset) {
        best = mid;
        high = mid - 1;
      } else {
        low = mid + 1;
      }
    }
    return best;
  }

  function scrollWordIntoView(span) {
    const rect = typeof span.getBoundingClientRect === 'function' ? span.getBoundingClientRect() : null;
    const viewportHeight = typeof window !== 'undefined' ? (window.innerHeight || document.documentElement?.clientHeight || 800) : 800;
    const needsScroll = !rect || rect.top < 80 || rect.bottom > (viewportHeight - 100);
    if (!needsScroll) return;
    const rate = parseFloat(els.voiceRateInput ? els.voiceRateInput.value : '1.0') || 1.0;
    const behavior = rect ? (rate > 1.5 ? 'auto' : 'smooth') : 'smooth';
    try {
      span.scrollIntoView({ block: 'nearest', behavior });
    } catch (_err) {
      if (typeof span.scrollIntoView === 'function') span.scrollIntoView();
    }
  }

  function highlightAtIndex(absIndex) {
    if (!session.wordMeta.length) return;

    const curr = session.currentWordIndex;
    if (curr >= 0 && curr < session.wordMeta.length) {
      const currentWord = session.wordMeta[curr];
      if (absIndex >= currentWord.start && absIndex < currentWord.end) return;
      if (curr + 1 < session.wordMeta.length) {
        const nextWord = session.wordMeta[curr + 1];
        if (absIndex >= nextWord.start && absIndex < nextWord.end) {
          if (session.wordSpans[curr]) session.wordSpans[curr].classList.remove('active');
          session.currentWordIndex = curr + 1;
          const nextSpan = session.wordSpans[curr + 1];
          if (nextSpan) {
            nextSpan.classList.add('active');
            scrollWordIntoView(nextSpan);
          }
          return;
        }
      }
    }

    const index = findWordIndexByChar(absIndex);
    if (index === -1 || index === session.currentWordIndex) return;
    if (session.currentWordIndex >= 0 && session.wordSpans[session.currentWordIndex]) {
      session.wordSpans[session.currentWordIndex].classList.remove('active');
    }
    session.currentWordIndex = index;
    const span = session.wordSpans[index];
    if (!span) return;
    span.classList.add('active');
    scrollWordIntoView(span);
  }

  function tokenize() {
    clearHighlight();
    const result = tokenizeReaderDOM(els.readerContent);
    session.wordSpans = result.spans;
    session.wordMeta = result.meta;
    session.fullSpokenText = result.text;
    return result;
  }

  function invalidateTokenization() {
    stopTTS();
    session.wordSpans = [];
    session.wordMeta = [];
    session.fullSpokenText = '';
    session.chunks = [];
    session.chunkIndex = 0;
    session.currentWordIndex = -1;
  }

  function stopEstimateTimer() {
    if (session.estimateTimer) {
      clearInterval(session.estimateTimer);
      session.estimateTimer = null;
    }
  }

  function startEstimateTimer(chunk, generation, { fromCurrentWord = false } = {}) {
    stopEstimateTimer();
    if (!session.wordMeta.length) return;
    const rate = clampNumber(els.voiceRateInput ? els.voiceRateInput.value : '1.0', 1.0, 0.5, 2.5);
    const startingChunkIndex = session.chunkIndex;
    const firstWord = findFirstWordEndingAfter(chunk.start);
    const chunkFirstWordIndex = firstWord === -1 ? session.wordMeta.length - 1 : firstWord;
    const lastWordIdx = findWordIndexByChar(chunk.end - 1);
    const lastWord = lastWordIdx >= chunkFirstWordIndex ? lastWordIdx : chunkFirstWordIndex;
    const firstWordIndex = (fromCurrentWord && session.currentWordIndex >= chunkFirstWordIndex && session.currentWordIndex <= lastWord)
      ? session.currentWordIndex
      : chunkFirstWordIndex;
    let elapsed = 0;
    if (firstWordIndex >= 0 && firstWordIndex < session.wordMeta.length) {
      highlightAtIndex(session.wordMeta[firstWordIndex].start);
    }

    session.estimateTimer = setInterval(() => {
      if (generation !== session.speechGeneration || session.finishing || session.state !== STATE_PLAYING || session.chunkIndex !== startingChunkIndex) {
        stopEstimateTimer();
        return;
      }
      elapsed += BOUNDARY_FALLBACK_MS;
      const wordsPerMs = (WORDS_PER_MIN * rate) / 60000;
      const estimatedOffset = Math.floor(elapsed * wordsPerMs);
      const index = Math.min(lastWord, firstWordIndex + estimatedOffset);
      if (index >= firstWordIndex && index !== session.currentWordIndex && index < session.wordMeta.length) {
        highlightAtIndex(session.wordMeta[index].start);
      }
    }, BOUNDARY_FALLBACK_MS);
  }

  function stopKeepAliveTimer() {
    if (session.keepAliveTimer) {
      clearInterval(session.keepAliveTimer);
      session.keepAliveTimer = null;
    }
  }

  function startKeepAliveTimer() {
    stopKeepAliveTimer();
    if (session.isMobile) return;
    session.keepAliveTimer = setInterval(() => {
      if (session.finishing || session.state !== STATE_PLAYING) return;
      try {
        if (session.synth && session.synth.speaking) {
          session.synth.pause();
          session.synth.resume();
        }
      } catch (_err) {}
    }, KEEP_ALIVE_MS);
  }

  function setState(nextState) {
    session.state = nextState;
    session.pausedAt = nextState === STATE_PAUSED ? (session.pausedAt || Date.now()) : 0;
    bar.renderState(nextState);
  }

  function buildUtterance(chunk, generation) {
    const voice = bar.getSelectedVoice();
    if (!voice || voice.localService !== true) return null;
    const utterance = new SpeechSynthesisUtterance(chunk.text);
    try { utterance.voice = voice; } catch (_err) { return null; }
    utterance.rate = clampNumber(els.voiceRateInput ? els.voiceRateInput.value : '1.0', 1.0, 0.5, 2.5);
    utterance.pitch = 1;
    session.chunkHasBoundary = false;

    utterance.onboundary = event => {
      if (generation !== session.speechGeneration || (event.name && event.name !== 'word')) return;
      if (typeof event.charIndex !== 'number' || !Number.isFinite(event.charIndex) || event.charIndex < 0) return;
      session.chunkHasBoundary = true;
      stopEstimateTimer();
      highlightAtIndex(chunk.start + event.charIndex);
    };
    utterance.onstart = () => {
      if (generation !== session.speechGeneration || session.finishing) return;
      if (!session.chunkHasBoundary) startEstimateTimer(chunk, generation);
    };
    utterance.onend = () => {
      if (generation !== session.speechGeneration || session.finishing) return;
      stopEstimateTimer();
      if (session.state === STATE_PLAYING && session.chunkIndex < session.chunks.length - 1) {
        session.chunkIndex += 1;
        speakChunk(session.chunks[session.chunkIndex], generation);
      } else if (session.state === STATE_PLAYING) {
        stopTTS();
      }
    };
    utterance.onerror = event => {
      if (generation !== session.speechGeneration || session.finishing) return;
      if (event.error === 'interrupted' || event.error === 'canceled') {
        stopEstimateTimer();
        stopKeepAliveTimer();
        if (session.state === STATE_PLAYING) {
          session.visibilityInterrupted = true;
          setState(STATE_PAUSED);
        }
        return;
      }
      if (event.error === 'not-allowed' || session.state !== STATE_IDLE) {
        const message = event.error === 'not-allowed'
          ? 'Speech permission was denied. Check your browser audio settings.'
          : 'Speech playback stopped unexpectedly. Try another voice or browser.';
        ui.showStatus(message, 'error');
        stopTTS();
      }
    };
    return utterance;
  }

  function speakChunk(chunk, generation = session.speechGeneration) {
    if (!session.supported || !session.synth) return false;
    session.currentUtterance = buildUtterance(chunk, generation);
    if (!session.currentUtterance) {
      stopTTS();
      ui.showStatus('No local speech voice is available. Install an offline voice in your device settings.', 'info');
      return false;
    }
    session.synth.speak(session.currentUtterance);
    return true;
  }

  function restartFromWord(index) {
    if (!session.supported || !session.synth || !session.fullSpokenText || !session.wordMeta.length) return false;
    const meta = session.wordMeta[index];
    const startChar = meta ? meta.start : 0;
    if (session.pageHideTimer) {
      clearTimeout(session.pageHideTimer);
      session.pageHideTimer = null;
    }
    session.chunks = chunkText(session.fullSpokenText.slice(startChar), startChar);
    session.chunkIndex = 0;
    session.finishing = false;
    session.visibilityInterrupted = false;
    session.speechCanceledWhileHidden = false;
    session.needsRestartOnResume = false;
    session.speechGeneration += 1;
    try { session.synth.cancel(); } catch (_err) {}
    setState(STATE_PLAYING);
    startKeepAliveTimer();
    if (session.chunks.length) {
      if (!speakChunk(session.chunks[0], session.speechGeneration)) return false;
      highlightAtIndex(startChar);
      return true;
    }
    stopTTS();
    return false;
  }

  function startSpeech(fromWordIndex = 0) {
    if (!session.supported || !session.synth) {
      ui.showStatus('Text-to-speech is not supported in your browser.', 'error');
      return;
    }
    if (!els.readerContent) return;
    if (!session.wordMeta.length) tokenize();
    if (!session.fullSpokenText || !session.wordMeta.length) {
      ui.showStatus('No text content available to read.', 'info');
      return;
    }
    const targetIndex = Math.max(0, Math.min(fromWordIndex, session.wordMeta.length - 1));
    if (restartFromWord(targetIndex)) ui.announceLive('Text-to-speech started.');
  }

  function pauseSpeech() {
    if (session.state !== STATE_PLAYING) return;
    stopEstimateTimer();
    stopKeepAliveTimer();
    if (session.isMobile) {
      session.speechGeneration += 1;
      try { session.synth.cancel(); } catch (_err) {}
    } else {
      try { session.synth.pause(); } catch (_err) {}
    }
    setState(STATE_PAUSED);
    ui.announceLive('Text-to-speech paused.');
  }

  function resumeSpeech() {
    if (session.state !== STATE_PAUSED) return;
    if (session.pageHideTimer) {
      clearTimeout(session.pageHideTimer);
      session.pageHideTimer = null;
    }
    const isLongPause = Boolean(session.pausedAt && (Date.now() - session.pausedAt > 10000));
    if (session.isMobile || session.speechCanceledWhileHidden || session.visibilityInterrupted || session.needsRestartOnResume || isLongPause) {
      if (!restartFromWord(session.currentWordIndex >= 0 ? session.currentWordIndex : 0)) return;
    } else {
      try { session.synth.resume(); } catch (_err) {}
      setState(STATE_PLAYING);
      startKeepAliveTimer();
      const activeChunk = session.chunks[session.chunkIndex];
      if (activeChunk && !session.chunkHasBoundary) {
        startEstimateTimer(activeChunk, session.speechGeneration, { fromCurrentWord: true });
      }
    }
    ui.announceLive('Text-to-speech resumed.');
  }

  function stopTTS() {
    if (session.finishing) return;
    const wasActive = session.state !== STATE_IDLE;
    session.finishing = true;
    session.speechGeneration += 1;
    session.visibilityInterrupted = false;
    session.speechCanceledWhileHidden = false;
    session.needsRestartOnResume = false;
    if (session.pageHideTimer) {
      clearTimeout(session.pageHideTimer);
      session.pageHideTimer = null;
    }
    stopEstimateTimer();
    stopKeepAliveTimer();
    if (session.supported && session.synth) {
      try { session.synth.cancel(); } catch (_err) {}
    }
    session.currentUtterance = null;
    clearHighlight();
    if (wasActive) setState(STATE_IDLE);
    session.finishing = false;
    if (wasActive) ui.announceLive('Text-to-speech stopped.');
  }

  function toggleTTS() {
    if (!session.supported || !session.synth) {
      ui.showStatus('Text-to-speech is not supported in your browser.', 'error');
      return;
    }
    if (session.state === STATE_PLAYING) pauseSpeech();
    else if (session.state === STATE_PAUSED) resumeSpeech();
    else startSpeech(0);
  }

  function pauseForHiddenPage() {
    if (session.state !== STATE_PLAYING) return;
    session.visibilityInterrupted = true;
    stopKeepAliveTimer();
    stopEstimateTimer();
    if (session.isMobile) {
      session.speechGeneration += 1;
      try { session.synth.cancel(); } catch (_err) {}
    } else {
      try { session.synth.pause(); } catch (_err) {}
    }
    setState(STATE_PAUSED);
  }

  function bindLifecycleEvents() {
    if (!session.supported || !session.synth) return;
    window.addEventListener('pagehide', () => {
      if (session.pageHideTimer) clearTimeout(session.pageHideTimer);
      pauseForHiddenPage();
      session.pageHideTimer = setTimeout(() => {
        session.pageHideTimer = null;
        if (session.visibilityInterrupted && session.state === STATE_PAUSED) {
          session.speechCanceledWhileHidden = true;
          try { session.synth.cancel(); } catch (_err) {}
        }
      }, PAGEHIDE_CANCEL_TIMEOUT);
    });
    window.addEventListener('pageshow', () => {
      if (session.pageHideTimer) {
        clearTimeout(session.pageHideTimer);
        session.pageHideTimer = null;
      }
    });
    document.addEventListener('visibilitychange', () => {
      if (typeof document !== 'undefined' && document.hidden) pauseForHiddenPage();
    });
  }

  return {
    bindLifecycleEvents,
    findWordIndexByChar,
    getSession: () => session,
    highlightAtIndex,
    invalidateTokenization,
    pauseSpeech,
    restartFromWord,
    resumeSpeech,
    setState,
    startSpeech,
    stopTTS,
    tokenize,
    toggleTTS
  };
}
