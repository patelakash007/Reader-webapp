import { clampNumber } from '../core/utils.mjs';
import {
  SPEED_STEPS,
  STATE_IDLE,
  STATE_PAUSED,
  STATE_PLAYING,
  VOICE_POLL_MS,
  VOICE_POLL_TIMEOUT,
  deduplicateAndSortVoices,
  resolveVoiceIndex
} from './core.mjs';

export function createAudioBar(context, { ui, onToggle, onStop, onRestart }) {
  const { els, runtime } = context;
  const session = runtime.tts;

  function renderState(nextState) {
    const idle = nextState === STATE_IDLE;
    const playing = nextState === STATE_PLAYING;
    const paused = nextState === STATE_PAUSED;

    if (els.ttsBtn) {
      els.ttsBtn.classList.toggle('active', playing || paused);
      els.ttsBtn.setAttribute('aria-pressed', playing ? 'true' : 'false');
      if (playing) {
        els.ttsBtn.innerHTML = '<span aria-hidden="true">&#x23F8;</span> Pause';
        els.ttsBtn.setAttribute('aria-label', 'Pause Read Aloud');
        els.ttsBtn.setAttribute('title', 'Pause Read Aloud');
      } else if (paused) {
        els.ttsBtn.innerHTML = '<span aria-hidden="true">&#x25B6;</span> Resume';
        els.ttsBtn.setAttribute('aria-label', 'Resume Read Aloud');
        els.ttsBtn.setAttribute('title', 'Resume Read Aloud');
      } else {
        els.ttsBtn.innerHTML = '<span aria-hidden="true">&#x1F50A;</span> Read Aloud';
        els.ttsBtn.setAttribute('aria-label', 'Start Read Aloud');
        els.ttsBtn.setAttribute('title', 'Start Read Aloud');
      }
    }
    if (els.ttsStopBtn) els.ttsStopBtn.disabled = idle;
    if (els.audioPlayerBar) els.audioPlayerBar.classList.toggle('active', !idle);
    if (els.audioPlayPauseBtn) {
      if (playing) {
        els.audioPlayPauseBtn.innerHTML = '<span aria-hidden="true">&#x23F8;</span>';
        els.audioPlayPauseBtn.setAttribute('aria-label', 'Pause narration');
        els.audioPlayPauseBtn.setAttribute('title', 'Pause narration');
      } else {
        els.audioPlayPauseBtn.innerHTML = '<span aria-hidden="true">&#x25B6;</span>';
        els.audioPlayPauseBtn.setAttribute('aria-label', paused ? 'Resume narration' : 'Play narration');
        els.audioPlayPauseBtn.setAttribute('title', paused ? 'Resume narration' : 'Play narration');
      }
    }
    if (els.audioStopBtn) els.audioStopBtn.disabled = idle;
    if (els.audioStatusText) els.audioStatusText.textContent = playing ? 'Speaking...' : paused ? 'Paused' : 'Speech Ready';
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
    els.voiceSelect.innerHTML = '';
    session.voices.forEach((voice, index) => {
      const option = document.createElement('option');
      option.value = voice.voiceURI || String(index);
      option.textContent = `${voice.name} (${voice.lang})${voice.default ? ' — default' : ''}`;
      option.dataset.voiceIndex = String(index);
      els.voiceSelect.appendChild(option);
    });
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
        if (session.voices.length && session.synth && 'onvoiceschanged' in session.synth) {
          session.synth.onvoiceschanged = null;
        }
      }
    }, VOICE_POLL_MS);
  }

  function initializeVoices() {
    if (!session.supported || !session.synth) return;
    populateVoices();
    if (session.voices.length) {
      if ('onvoiceschanged' in session.synth) session.synth.onvoiceschanged = null;
      return;
    }
    if ('onvoiceschanged' in session.synth) {
      session.synth.onvoiceschanged = () => {
        populateVoices();
        if (session.voices.length && 'onvoiceschanged' in session.synth) {
          session.synth.onvoiceschanged = null;
        }
      };
    }
    pollVoices();
  }

  function getSelectedVoice() {
    if (!session.voices.length || !els.voiceSelect) return null;
    const value = els.voiceSelect.value;
    return session.voices.find(voice => voice.voiceURI === value) || session.voices[parseInt(value, 10)] || session.voices[0] || null;
  }

  function cycleVoiceSpeed() {
    const current = parseFloat(els.voiceRateInput ? els.voiceRateInput.value : '1.0') || 1.0;
    const nextSpeed = SPEED_STEPS.find(s => s > current + 0.049) ?? SPEED_STEPS[0];
    if (els.voiceRateInput) els.voiceRateInput.value = nextSpeed;
    if (els.voiceRateVal) els.voiceRateVal.textContent = `${nextSpeed.toFixed(1)}x`;
    if (els.audioSpeedBtn) els.audioSpeedBtn.textContent = `${nextSpeed.toFixed(1)}x`;
    ui.announceLive(`Speech speed changed to ${nextSpeed.toFixed(1)}x.`);
    if (session.state === STATE_PLAYING) onRestart();
  }

  function bindEvents() {
    if (els.ttsBtn) els.ttsBtn.addEventListener('click', onToggle);
    if (els.ttsStopBtn) els.ttsStopBtn.addEventListener('click', onStop);
    if (els.audioPlayPauseBtn) els.audioPlayPauseBtn.addEventListener('click', onToggle);
    if (els.audioStopBtn) els.audioStopBtn.addEventListener('click', onStop);
    if (els.audioSpeedBtn) els.audioSpeedBtn.addEventListener('click', cycleVoiceSpeed);
    if (els.voiceSelect) {
      els.voiceSelect.addEventListener('change', () => {
        if (session.state === STATE_PLAYING) onRestart();
      });
    }
    if (els.voiceRateInput && els.voiceRateVal) {
      els.voiceRateInput.addEventListener('input', () => {
        const value = clampNumber(els.voiceRateInput.value, 1.0, 0.5, 2.5);
        els.voiceRateInput.value = value;
        els.voiceRateVal.textContent = `${value.toFixed(1)}x`;
        if (els.audioSpeedBtn) els.audioSpeedBtn.textContent = `${value.toFixed(1)}x`;
      });
      els.voiceRateInput.addEventListener('change', () => {
        const value = clampNumber(els.voiceRateInput.value, 1.0, 0.5, 2.5);
        ui.announceLive(`Speech speed changed to ${value.toFixed(1)}x.`);
        if (session.state === STATE_PLAYING) onRestart();
      });
    }
  }

  return {
    bindEvents,
    cycleVoiceSpeed,
    getSelectedVoice,
    initializeVoices,
    populateVoices,
    renderState
  };
}
