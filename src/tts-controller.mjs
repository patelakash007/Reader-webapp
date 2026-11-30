import {
  BOUNDARY_FALLBACK_MS,
  KEEP_ALIVE_MS,
  PAGEHIDE_CANCEL_TIMEOUT,
  SPEED_STEPS,
  STATE_IDLE,
  STATE_PAUSED,
  STATE_PLAYING,
  VOICE_POLL_MS,
  VOICE_POLL_TIMEOUT,
  WORDS_PER_MIN
} from './constants.mjs';
import { clampNumber, getDoc, isListenSectionOpen } from './utils.mjs';
import {
  chunkText,
  createLazyChunkIndexer,
  deduplicateAndSortVoices,
  resolveVoiceIndex,
  tokenizeReaderDOM
} from './tts-core.mjs';

const ICON_PLAY = '<svg class="icon" aria-hidden="true" viewBox="0 0 24 24" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"/></svg>';
const ICON_PAUSE = '<svg class="icon" aria-hidden="true" viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="4" width="4" height="16" rx="1"/><rect x="14" y="4" width="4" height="16" rx="1"/></svg>';

export function createTTS(context, { ui }) {
  const { els, runtime } = context;
  const session = runtime.tts;
  let initialized = false;
  let lazyIndexer = null;
  let queuedChunkCount = 0;

  function clearPageHideTimer() {
    if (session.pageHideTimer) {
      clearTimeout(session.pageHideTimer);
      session.pageHideTimer = null;
    }
  }

  function clearHighlight() {
    if (session.activeSpan) {
      session.activeSpan.classList.remove('active');
      session.activeSpan = null;
    }
    if (session.currentWordIndex >= 0 && session.wordSpans[session.currentWordIndex]) {
      session.wordSpans[session.currentWordIndex].classList.remove('active');
    }
    session.currentWordIndex = -1;
  }

  function ensureWordSpan(wordIndex) {
    let span = session.wordSpans[wordIndex];
    if (span) return span;
    if (!lazyIndexer) return null;
    const meta = session.wordMeta[wordIndex];
    if (!meta || typeof meta.chunkIdx !== 'number') return null;
    const doc = getDoc(context);
    lazyIndexer.tokenizeChunkIndex(meta.chunkIdx, doc || document);
    session.fullSpokenText = lazyIndexer.text;
    span = session.wordSpans[wordIndex];
    return span || null;
  }

  function tokenizeElementChunk(element) {
    if (!element || !lazyIndexer) return false;
    const doc = getDoc(context);
    const didWrap = lazyIndexer.tokenizeElement(element, doc || document);
    session.fullSpokenText = lazyIndexer.text;
    return didWrap;
  }

  function appendNextLazyChunkToSpeech() {
    if (!lazyIndexer) return false;
    while (lazyIndexer) {
      let raw;
      let startOffset;
      if (queuedChunkCount < lazyIndexer.chunkEntries.length) {
        const entry = lazyIndexer.chunkEntries[queuedChunkCount];
        queuedChunkCount += 1;
        raw = lazyIndexer.text.slice(entry.startCharOffset, entry.endCharOffset);
        startOffset = entry.startCharOffset;
      } else {
        if (!lazyIndexer.hasMore() && runtime.reader && typeof runtime.reader.flushRender === 'function') {
          runtime.reader.flushRender();
        }
        if (!lazyIndexer.hasMore()) return false;
        const next = lazyIndexer.indexNextChunk();
        if (!next) return false;
        queuedChunkCount = lazyIndexer.chunkEntries.length;
        session.fullSpokenText = lazyIndexer.text;
        raw = next.deltaText;
        startOffset = next.startOffset;
      }
      let trimStart = 0;
      while (trimStart < raw.length && /\s/.test(raw[trimStart])) trimStart += 1;
      if (trimStart >= raw.length) continue;
      const newChunks = chunkText(raw.slice(trimStart), startOffset + trimStart);
      if (newChunks.length) {
        for (let i = 0; i < newChunks.length; i += 1) {
          session.chunks.push(newChunks[i]);
        }
        return true;
      }
    }
    return false;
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

  function shouldScrollSpan(span) {
    if (!span || typeof span.getBoundingClientRect !== 'function') return true;
    const rect = span.getBoundingClientRect();
    if (!rect) return true;
    const viewportHeight = typeof window !== 'undefined'
      ? (window.innerHeight || (typeof document !== 'undefined' && document.documentElement?.clientHeight) || 800)
      : 800;
    return !(rect.top >= 80 && rect.bottom <= (viewportHeight - 100));
  }

  function scrollSpanIntoView(span) {
    if (!span) return;
    const rate = parseFloat(els.voiceRateInput ? els.voiceRateInput.value : '1.0') || 1.0;
    const reducedMotion = typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const scrollBehavior = (rate > 1.5 || reducedMotion) ? 'auto' : 'smooth';
    try {
      span.scrollIntoView({ block: 'nearest', behavior: scrollBehavior });
    } catch (err) {
      if (typeof span.scrollIntoView === 'function') span.scrollIntoView();
    }
  }

  function activateWordIndex(index, prevIndex) {
    const nextSpan = ensureWordSpan(index);
    // Read geometry BEFORE writing classList to eliminate forced synchronous layout thrashing
    const needsScroll = nextSpan ? shouldScrollSpan(nextSpan) : false;
    if (prevIndex >= 0 && session.wordSpans[prevIndex]) {
      session.wordSpans[prevIndex].classList.remove('active');
    } else if (session.activeSpan && session.activeSpan !== nextSpan) {
      session.activeSpan.classList.remove('active');
    }
    session.currentWordIndex = index;
    session.activeSpan = nextSpan || null;
    if (!nextSpan) return;
    nextSpan.classList.add('active');
    if (needsScroll) scrollSpanIntoView(nextSpan);
  }

  function highlightAtIndex(absIndex) {
    const meta = session.wordMeta;
    const metaLen = meta.length;
    if (!metaLen) return;

    // Fast-path short-circuits: check current word and next word
    const curr = session.currentWordIndex;
    if (curr >= 0 && curr < metaLen) {
      const w = meta[curr];
      if (absIndex >= w.start && absIndex < w.end) return;
      if (curr + 1 < metaLen) {
        const next = meta[curr + 1];
        if (absIndex >= next.start && absIndex < next.end) {
          activateWordIndex(curr + 1, curr);
          return;
        }
      }
    }

    const index = findWordIndexByChar(absIndex);
    if (index === -1 || index === curr) return;
    activateWordIndex(index, curr);
  }

  function tokenize(targetWordIndex = 0) {
    clearHighlight();
    const doc = getDoc(context);
    const indexer = createLazyChunkIndexer(els.readerContent);
    if (indexer) {
      lazyIndexer = indexer;
      queuedChunkCount = 0;
      const desiredIdx = Math.max(0, targetWordIndex);
      indexer.indexUpToWord(desiredIdx);
      if (indexer.wordMeta.length <= desiredIdx && runtime.reader && typeof runtime.reader.flushRender === 'function') {
        runtime.reader.flushRender();
        indexer.indexUpToWord(desiredIdx);
      }
      session.wordSpans = indexer.wordSpans;
      session.wordMeta = indexer.wordMeta;
      session.chunkEntries = indexer.chunkEntries;
      session.fullSpokenText = indexer.text;
      if (indexer.wordMeta.length > 0) {
        const clampedIdx = Math.min(desiredIdx, indexer.wordMeta.length - 1);
        ensureWordSpan(clampedIdx);
      }
      return { spans: session.wordSpans, meta: session.wordMeta, text: session.fullSpokenText };
    }

    if (runtime.reader && typeof runtime.reader.flushRender === 'function') {
      runtime.reader.flushRender();
    }
    lazyIndexer = null;
    queuedChunkCount = 0;
    session.chunkEntries = [];
    const result = doc ? tokenizeReaderDOM(els.readerContent, doc) : tokenizeReaderDOM(els.readerContent);
    session.wordSpans = result.spans;
    session.wordMeta = result.meta;
    session.fullSpokenText = result.text;
    return result;
  }

  function invalidateTokenization() {
    stopTTS();
    session.wordSpans = [];
    session.wordMeta = [];
    session.chunkEntries = [];
    session.activeSpan = null;
    lazyIndexer = null;
    queuedChunkCount = 0;
    session.fullSpokenText = '';
    session.chunks = [];
    session.chunkIndex = 0;
    session.currentWordIndex = -1;
  }

  function populateVoices() {
    if (!session.supported || !els.voiceSelect) return;
    const list = session.synth.getVoices();
    if (!list || !list.length) return;
    const sorted = deduplicateAndSortVoices(Array.from(list));
    const signature = sorted.map(v => `${v.voiceURI || v.name}|${v.lang}`).join(';');
    if (signature && signature === session.voicesSignature) return;
    session.voicesSignature = signature;
    session.voices = sorted;
    const previousSelection = els.voiceSelect.value || '';
    const doc = getDoc(context);
    els.voiceSelect.innerHTML = '';
    if (doc && typeof doc.createElement === 'function') {
      const target = typeof doc.createDocumentFragment === 'function'
        ? doc.createDocumentFragment()
        : els.voiceSelect;
      for (let index = 0; index < session.voices.length; index += 1) {
        const voice = session.voices[index];
        const option = doc.createElement('option');
        option.value = voice.voiceURI || String(index);
        option.textContent = `${voice.name} (${voice.lang})${voice.default ? ' — default' : ''}`;
        target.appendChild(option);
      }
      if (target !== els.voiceSelect) els.voiceSelect.appendChild(target);
    }
    const userLanguage = (typeof navigator !== 'undefined' && navigator.language) || 'en-US';
    const selectedIndex = resolveVoiceIndex(session.voices, previousSelection, userLanguage);
    if (selectedIndex >= 0) els.voiceSelect.value = session.voices[selectedIndex].voiceURI || String(selectedIndex);
  }

  function pollVoices() {
    if (!session.supported) return;
    let elapsed = 0;
    const intervalId = setInterval(() => {
      elapsed += VOICE_POLL_MS;
      populateVoices();
      if (session.voices.length || elapsed >= VOICE_POLL_TIMEOUT) {
        clearInterval(intervalId);
      }
    }, VOICE_POLL_MS);
  }

  function getSelectedVoice() {
    if (!session.voices.length || !els.voiceSelect) return null;
    const value = String(els.voiceSelect.value ?? '');
    const byUri = session.voices.find(voice => voice.voiceURI === value);
    if (byUri) return byUri;
    if (/^\d+$/.test(value)) {
      const byIndex = session.voices[Number(value)];
      if (byIndex) return byIndex;
    }
    return session.voices[0] || null;
  }

  function stopEstimateTimer() {
    if (session.estimateTimer) {
      clearInterval(session.estimateTimer);
      session.estimateTimer = null;
    }
  }

  function startEstimateTimer(chunk, generation) {
    stopEstimateTimer();
    if (!session.wordMeta.length) return;
    const rate = clampNumber(els.voiceRateInput ? els.voiceRateInput.value : '1.0', 1.0, 0.5, 2.5);
    const startingChunkIndex = session.chunkIndex;
    const firstWord = findFirstWordEndingAfter(chunk.start);
    const chunkFirstWordIndex = firstWord === -1 ? session.wordMeta.length - 1 : firstWord;
    const lastWordIdx = findWordIndexByChar(chunk.end - 1);
    const lastWord = lastWordIdx >= chunkFirstWordIndex ? lastWordIdx : chunkFirstWordIndex;
    const firstWordIndex = (session.currentWordIndex >= chunkFirstWordIndex && session.currentWordIndex <= lastWord)
      ? session.currentWordIndex
      : chunkFirstWordIndex;
    let elapsed = 0;
    if (firstWordIndex >= 0 && firstWordIndex < session.wordMeta.length) highlightAtIndex(session.wordMeta[firstWordIndex].start);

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
      } catch (err) {}
    }, KEEP_ALIVE_MS);
  }

  function updateSpeedDisplay(value) {
    const label = `${value.toFixed(1)}x`;
    if (els.voiceRateVal) els.voiceRateVal.textContent = label;
    if (els.audioSpeedBtn) {
      els.audioSpeedBtn.textContent = label;
      if (typeof els.audioSpeedBtn.setAttribute === 'function') {
        els.audioSpeedBtn.setAttribute('aria-label', `Narration speed: ${label}`);
      }
    }
  }

  function setState(nextState) {
    session.state = nextState;
    const idle = nextState === STATE_IDLE;
    const playing = nextState === STATE_PLAYING;
    const paused = nextState === STATE_PAUSED;
    session.isSpeaking = playing || paused;
    session.pausedAt = paused ? (session.pausedAt || Date.now()) : 0;

    if (els.ttsBtn) {
      els.ttsBtn.classList.toggle('active', playing || paused);
      els.ttsBtn.setAttribute('aria-pressed', playing ? 'true' : 'false');
      if (playing) {
        els.ttsBtn.innerHTML = `${ICON_PAUSE} Pause`;
        els.ttsBtn.setAttribute('aria-label', 'Pause Read Aloud');
        els.ttsBtn.setAttribute('title', 'Pause Read Aloud');
      } else if (paused) {
        els.ttsBtn.innerHTML = `${ICON_PLAY} Resume`;
        els.ttsBtn.setAttribute('aria-label', 'Resume Read Aloud');
        els.ttsBtn.setAttribute('title', 'Resume Read Aloud');
      } else {
        els.ttsBtn.innerHTML = `${ICON_PLAY} Read Aloud`;
        els.ttsBtn.setAttribute('aria-label', 'Start Read Aloud');
        els.ttsBtn.setAttribute('title', 'Start Read Aloud');
      }
    }
    if (els.ttsStopBtn) els.ttsStopBtn.disabled = idle;
    if (els.audioPlayerBar) {
      if (els.audioPlayerBar.classList && typeof els.audioPlayerBar.classList.toggle === 'function') {
        els.audioPlayerBar.classList.toggle('active', !idle);
      }
      if (typeof els.audioPlayerBar.setAttribute === 'function') {
        els.audioPlayerBar.setAttribute('aria-hidden', idle ? 'true' : 'false');
      }
      if (ui && typeof ui.setContainerFocusable === 'function') {
        ui.setContainerFocusable(els.audioPlayerBar, !idle);
      }
    }
    if (els.audioPlayPauseBtn) {
      if (typeof els.audioPlayPauseBtn.setAttribute === 'function') {
        els.audioPlayPauseBtn.setAttribute('aria-pressed', playing ? 'true' : 'false');
      }
      if (playing) {
        els.audioPlayPauseBtn.innerHTML = ICON_PAUSE;
        els.audioPlayPauseBtn.setAttribute('aria-label', 'Pause narration');
        els.audioPlayPauseBtn.setAttribute('title', 'Pause narration');
      } else {
        els.audioPlayPauseBtn.innerHTML = ICON_PLAY;
        els.audioPlayPauseBtn.setAttribute('aria-label', paused ? 'Resume narration' : 'Play narration');
        els.audioPlayPauseBtn.setAttribute('title', paused ? 'Resume narration' : 'Play narration');
      }
    }
    if (els.audioStopBtn) els.audioStopBtn.disabled = idle;
    if (els.audioStatusText) els.audioStatusText.textContent = playing ? 'Speaking...' : paused ? 'Paused' : 'Speech Ready';
    if (els.readerContent && els.readerContent.classList && typeof els.readerContent.classList.toggle === 'function') {
      els.readerContent.classList.toggle('tts-interactive', playing || paused || isListenSectionOpen(context));
    }
  }

  function buildUtterance(chunk, generation) {
    const utterance = new SpeechSynthesisUtterance(chunk.text);
    const voice = getSelectedVoice();
    if (voice) {
      try {
        utterance.voice = voice;
        if (voice.lang) utterance.lang = voice.lang;
      } catch (err) {}
    }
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
      if (session.state === STATE_PLAYING) {
        if (session.chunkIndex < session.chunks.length - 1 || appendNextLazyChunkToSpeech()) {
          session.chunkIndex += 1;
          speakChunk(session.chunks[session.chunkIndex], generation);
        } else {
          stopTTS();
        }
      }
    };
    utterance.onerror = event => {
      if (generation !== session.speechGeneration || session.finishing) return;
      if (event.error === 'interrupted' || event.error === 'canceled') {
        stopEstimateTimer();
        if (session.state === STATE_PLAYING) stopTTS();
        else if (session.state === STATE_PAUSED) session.visibilityInterrupted = true;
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
    try {
      session.currentUtterance = buildUtterance(chunk, generation);
      session.synth.speak(session.currentUtterance);
      return true;
    } catch (err) {
      const isPermissionError = Boolean(err && (err.name === 'NotAllowedError' || /not-allowed/i.test(String(err.message || ''))));
      const message = isPermissionError
        ? 'Speech permission was denied. Check your browser audio settings.'
        : 'Speech playback stopped unexpectedly. Try another voice or browser.';
      ui.showStatus(message, 'error');
      stopTTS();
      return false;
    }
  }

  function restartFromWord(index) {
    if (!session.supported || !session.synth || !session.fullSpokenText || !session.wordMeta.length) return false;
    clearPageHideTimer();
    const meta = session.wordMeta[index];
    const startChar = meta ? meta.start : 0;
    session.chunks = chunkText(session.fullSpokenText.slice(startChar), startChar);
    queuedChunkCount = lazyIndexer ? lazyIndexer.chunkEntries.length : 0;
    session.chunkIndex = 0;
    session.finishing = false;
    session.visibilityInterrupted = false;
    session.speechCanceledWhileHidden = false;
    session.speechGeneration += 1;
    try { session.synth.cancel(); } catch (err) {}
    setState(STATE_PLAYING);
    startKeepAliveTimer();
    if (session.chunks.length) {
      if (speakChunk(session.chunks[0], session.speechGeneration)) {
        highlightAtIndex(startChar);
        return true;
      }
      return false;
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
    if (!session.wordMeta.length) {
      tokenize(fromWordIndex);
    } else if (lazyIndexer && fromWordIndex >= session.wordMeta.length) {
      lazyIndexer.indexUpToWord(fromWordIndex);
      if (lazyIndexer.wordMeta.length <= fromWordIndex && runtime.reader && typeof runtime.reader.flushRender === 'function') {
        runtime.reader.flushRender();
        lazyIndexer.indexUpToWord(fromWordIndex);
      }
      session.fullSpokenText = lazyIndexer.text;
    }
    if (!session.fullSpokenText || !session.wordMeta.length) {
      ui.showStatus('No text content available to read.', 'info');
      return;
    }
    const targetIndex = Math.max(0, Math.min(fromWordIndex, session.wordMeta.length - 1));
    if (restartFromWord(targetIndex)) {
      ui.announceLive('Text-to-speech started.');
    }
  }

  function pauseSynthForPause() {
    stopEstimateTimer();
    stopKeepAliveTimer();
    if (session.isMobile) {
      session.speechGeneration += 1;
      try { session.synth.cancel(); } catch (err) {}
    } else {
      try { session.synth.pause(); } catch (err) {}
    }
    setState(STATE_PAUSED);
  }

  function pauseSpeech() {
    if (session.state !== STATE_PLAYING) return;
    pauseSynthForPause();
    ui.announceLive('Text-to-speech paused.');
  }

  function resumeSpeech() {
    if (session.state !== STATE_PAUSED) return;
    clearPageHideTimer();
    const isLongPause = Boolean(session.pausedAt && (Date.now() - session.pausedAt > 10000));
    if (session.isMobile || session.speechCanceledWhileHidden || session.visibilityInterrupted || isLongPause) {
      if (!restartFromWord(session.currentWordIndex >= 0 ? session.currentWordIndex : 0)) return;
    } else {
      try { session.synth.resume(); } catch (err) {}
      setState(STATE_PLAYING);
      startKeepAliveTimer();
      if (!session.chunkHasBoundary && session.chunks[session.chunkIndex]) {
        startEstimateTimer(session.chunks[session.chunkIndex], session.speechGeneration);
      }
    }
    ui.announceLive('Text-to-speech resumed.');
  }

  function stopTTS() {
    if (session.finishing) return;
    clearPageHideTimer();
    const wasActive = session.state !== STATE_IDLE;
    session.finishing = true;
    session.speechGeneration += 1;
    session.visibilityInterrupted = false;
    session.speechCanceledWhileHidden = false;
    stopEstimateTimer();
    stopKeepAliveTimer();
    if (session.supported && session.synth) {
      try { session.synth.cancel(); } catch (err) {}
    }
    session.currentUtterance = null;
    clearHighlight();
    if (wasActive) {
      setState(STATE_IDLE);
    }
    session.finishing = false;
    if (wasActive) {
      ui.announceLive('Text-to-speech stopped.');
    }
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

  function cycleVoiceSpeed() {
    const current = parseFloat(els.voiceRateInput ? els.voiceRateInput.value : '1.0') || 1.0;
    const nextSpeed = SPEED_STEPS.find(s => s > current + 0.049) ?? SPEED_STEPS[0];
    if (els.voiceRateInput) els.voiceRateInput.value = nextSpeed;
    updateSpeedDisplay(nextSpeed);
    ui.announceLive(`Speech speed changed to ${nextSpeed.toFixed(1)}x.`);
    if (session.state === STATE_PLAYING) restartFromWord(session.currentWordIndex >= 0 ? session.currentWordIndex : 0);
    else if (session.state === STATE_PAUSED) session.visibilityInterrupted = true;
  }

  function pauseForBackground() {
    if (session.state !== STATE_PLAYING) return;
    session.visibilityInterrupted = true;
    pauseSynthForPause();
  }

  function handlePageHide() {
    clearPageHideTimer();
    pauseForBackground();
    if (session.state === STATE_PAUSED) {
      session.pageHideTimer = setTimeout(() => {
        session.pageHideTimer = null;
        if (session.state !== STATE_PAUSED) return;
        session.speechCanceledWhileHidden = true;
        session.speechGeneration += 1;
        try { session.synth.cancel(); } catch (err) {}
      }, PAGEHIDE_CANCEL_TIMEOUT);
    }
  }

  function handlePageShow() {
    clearPageHideTimer();
  }

  function handleVisibilityChange() {
    const doc = getDoc(context);
    if (doc && doc.hidden) {
      pauseForBackground();
    }
  }

  function bindEvents() {
    if (initialized) return;
    initialized = true;
    if (els.ttsBtn) els.ttsBtn.addEventListener('click', toggleTTS);
    if (els.ttsStopBtn) els.ttsStopBtn.addEventListener('click', stopTTS);
    if (els.audioPlayPauseBtn) els.audioPlayPauseBtn.addEventListener('click', toggleTTS);
    if (els.audioStopBtn) els.audioStopBtn.addEventListener('click', stopTTS);
    if (els.audioSpeedBtn) els.audioSpeedBtn.addEventListener('click', cycleVoiceSpeed);
    if (els.voiceSelect) {
      els.voiceSelect.addEventListener('change', () => {
        if (session.state === STATE_PLAYING) restartFromWord(session.currentWordIndex >= 0 ? session.currentWordIndex : 0);
        else if (session.state === STATE_PAUSED) session.visibilityInterrupted = true;
      });
    }
    if (els.voiceRateInput) {
      els.voiceRateInput.addEventListener('input', () => {
        const value = clampNumber(els.voiceRateInput.value, 1.0, 0.5, 2.5);
        els.voiceRateInput.value = value;
        updateSpeedDisplay(value);
      });
      els.voiceRateInput.addEventListener('change', () => {
        const value = clampNumber(els.voiceRateInput.value, 1.0, 0.5, 2.5);
        ui.announceLive(`Speech speed changed to ${value.toFixed(1)}x.`);
        if (session.state === STATE_PLAYING) restartFromWord(session.currentWordIndex >= 0 ? session.currentWordIndex : 0);
        else if (session.state === STATE_PAUSED) session.visibilityInterrupted = true;
      });
    }
    if (session.supported && session.synth) {
      if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
        window.addEventListener('pagehide', handlePageHide);
        window.addEventListener('pageshow', handlePageShow);
      }
      const doc = getDoc(context);
      if (doc && typeof doc.addEventListener === 'function') {
        doc.addEventListener('visibilitychange', handleVisibilityChange);
      }
    }
  }

  function initializeVoices() {
    if (!session.supported || !session.synth) return;
    populateVoices();
    if ('onvoiceschanged' in session.synth) {
      session.synth.onvoiceschanged = populateVoices;
    }
    if (!session.voices.length) {
      pollVoices();
    }
  }

  return {
    bindEvents,
    initializeVoices,
    cycleVoiceSpeed,
    findWordIndexByChar,
    getSession: () => session,
    handlePageHide,
    handlePageShow,
    highlightAtIndex,
    invalidateTokenization,
    pauseSpeech,
    populateVoices,
    restartFromWord,
    resumeSpeech,
    startSpeech,
    stopTTS,
    tokenize,
    tokenizeElementChunk,
    toggleTTS
  };
}
