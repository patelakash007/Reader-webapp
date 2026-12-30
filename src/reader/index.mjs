import { formatError, getElementTarget, getScrollTop } from '../core/utils.mjs';
import { enforceExtractedTextLimit } from '../parser/text-decode.mjs';
import { cancelPendingRender, createReaderRenderer } from './renderer.mjs';
import { createReaderNavigation } from './navigation.mjs';

export function createReader(context, { ui, tts, getSettings }) {
  const { els, state } = context;
  let initialized = false;
  let scrollProgressPending = false;

  function applyTextColor() {
    const settings = getSettings();
    if (settings) settings.applyTextColor(state.currentTextColor);
  }

  const { renderTextAsync } = createReaderRenderer(context, { ui, tts, applyTextColor });
  const {
    collapseMobileSheet,
    expandMobileSheet,
    isMobileSheetLayout,
    reconcileLayoutOnResize,
    resetToolbarTimer,
    toggleMobileSheet
  } = createReaderNavigation(context, { ui, getSettings });

  function updateMarginOnResize() {
    const settings = getSettings();
    if (settings && els.marginInput) settings.updateMarginStyle(parseFloat(els.marginInput.value));
    reconcileLayoutOnResize();
  }

  function enterReader() {
    if (els.inputView) els.inputView.classList.add('hidden');
    if (els.readerView) els.readerView.classList.add('active');
    if (els.backBtn) els.backBtn.classList.add('show');
    if (els.toolbar) els.toolbar.classList.remove('hidden-bar', 'expanded');
    if (els.sheetBackdrop) els.sheetBackdrop.classList.remove('show');
    if (typeof document !== 'undefined' && document.body) {
      document.body.classList.remove('mobile-sheet-active');
    }
    if (els.mobileFab) {
      els.mobileFab.classList.add('reader-active');
      els.mobileFab.classList.remove('active');
      els.mobileFab.setAttribute('aria-expanded', 'false');
      els.mobileFab.setAttribute('aria-label', 'Open Reading Settings');
    }
    const settings = getSettings();
    if (settings) settings.resetSettingsSections();
    if (els.toolbar) ui.setContainerFocusable(els.toolbar, true);
    resetToolbarTimer();
    if (typeof window !== 'undefined' && window.scrollTo) {
      window.setTimeout(() => window.scrollTo(0, 0), 50);
    }
  }

  function goBack() {
    cancelPendingRender(context, { clearContent: true });
    if (typeof window !== 'undefined' && window.clearTimeout) {
      window.clearTimeout(state.toolbarTimer);
      state.toolbarTimer = null;
    }
    if (tts && typeof tts.stopTTS === 'function') tts.stopTTS();
    if (tts && typeof tts.invalidateTokenization === 'function') tts.invalidateTokenization();
    collapseMobileSheet({ restoreFocus: false });
    ui.hideLoader();
    if (els.readerView) els.readerView.classList.remove('active');
    if (els.inputView) els.inputView.classList.remove('hidden');
    if (els.backBtn) els.backBtn.classList.remove('show');
    if (els.toolbar) {
      els.toolbar.classList.add('hidden-bar');
      ui.setContainerFocusable(els.toolbar, false);
    }
    if (els.mobileFab) els.mobileFab.classList.remove('reader-active');
    if (els.pasteArea && state.currentText && els.pasteArea.value !== state.currentText) {
      els.pasteArea.value = state.currentText;
    }
    toggleClearBtn();
    if (els.progressBar) els.progressBar.style.width = '0%';
    const focusTarget = els.pasteArea && typeof els.pasteArea.focus === 'function'
      ? els.pasteArea
      : (els.readBtn && typeof els.readBtn.focus === 'function' ? els.readBtn : null);
    if (focusTarget) {
      try { focusTarget.focus(); } catch (_err) {}
    }
  }

  function loadTextFlow(text) {
    if (!text || !text.trim()) {
      ui.showStatus('Please paste text first.', 'error');
      return;
    }
    let safeText;
    try {
      safeText = enforceExtractedTextLimit(text, 'pasted text');
    } catch (err) {
      ui.showStatus(formatError(err), 'error');
      return;
    }
    ui.clearStatus();
    state.currentText = safeText;
    renderTextAsync(state.currentText, enterReader);
  }

  function loadFromPaste() {
    if (!els.pasteArea) return;
    cancelPendingRender(context);
    ui.hideLoader();
    loadTextFlow(els.pasteArea.value);
  }

  function toggleClearBtn() {
    if (!els.clearBtn || !els.pasteArea) return;
    els.clearBtn.style.display = els.pasteArea.value.trim() ? 'block' : 'none';
  }

  function clearText() {
    cancelPendingRender(context, { clearContent: true });
    if (tts && typeof tts.invalidateTokenization === 'function') tts.invalidateTokenization();
    ui.hideLoader();
    state.currentText = '';
    if (els.pasteArea) els.pasteArea.value = '';
    toggleClearBtn();
    ui.showStatus('Text cleared.', 'success');
  }

  function updateReadingProgress() {
    if (!els.readerView || !els.readerView.classList.contains('active') || !els.progressBar || scrollProgressPending) return;
    scrollProgressPending = true;

    const executeProgress = () => {
      scrollProgressPending = false;
      if (!els.readerView || !els.readerView.classList.contains('active') || !els.progressBar) return;
      const winScroll = getScrollTop();
      const docHeight = typeof document !== 'undefined' && document.documentElement ? document.documentElement.scrollHeight : 0;
      const clientHeight = typeof document !== 'undefined' && document.documentElement ? document.documentElement.clientHeight : 0;
      const height = docHeight - clientHeight;
      const scrolled = height > 0 ? (winScroll / height) * 100 : 0;
      els.progressBar.style.width = `${scrolled}%`;
    };

    if (typeof window !== 'undefined' && window.requestAnimationFrame) {
      window.requestAnimationFrame(executeProgress);
    } else {
      executeProgress();
    }
  }

  function handleWordClick(event) {
    const session = tts && typeof tts.getSession === 'function' ? tts.getSession() : null;
    if (!session || !session.supported) return;

    if (typeof window !== 'undefined' && window.getSelection) {
      const selection = window.getSelection();
      if (selection && (!selection.isCollapsed || (selection.toString && selection.toString().length > 0))) {
        return;
      }
    }

    const target = getElementTarget(event.target);
    if (!target || target.closest('a, button, input')) return;

    let currentTarget = target;
    if (!session.wordMeta.length) {
      tts.tokenize();
      if (typeof document !== 'undefined' && typeof document.elementFromPoint === 'function' && typeof event.clientX === 'number' && typeof event.clientY === 'number') {
        const el = document.elementFromPoint(event.clientX, event.clientY);
        if (el) currentTarget = el;
      }
    }

    const wordElement = currentTarget.closest('.tts-word');
    if (!wordElement || !wordElement.hasAttribute('data-word-idx')) return;
    const index = parseInt(wordElement.getAttribute('data-word-idx'), 10);
    if (!Number.isNaN(index) && index >= 0 && index < session.wordMeta.length) tts.startSpeech(index);
  }

  function isOutsideReaderControls(target) {
    return els.readerView && els.readerView.classList.contains('active')
      && els.toolbar && !els.toolbar.contains(target)
      && els.backBtn && !els.backBtn.contains(target)
      && els.mobileFab && !els.mobileFab.contains(target)
      && els.sheetBackdrop && !els.sheetBackdrop.contains(target);
  }

  function bindEvents() {
    if (initialized) return;
    initialized = true;
    if (els.readBtn) els.readBtn.addEventListener('click', loadFromPaste);
    if (els.clearBtn) els.clearBtn.addEventListener('click', clearText);
    if (els.backBtn) els.backBtn.addEventListener('click', goBack);
    if (els.readerContent) els.readerContent.addEventListener('click', handleWordClick);
    if (els.pasteArea) {
      els.pasteArea.addEventListener('input', () => {
        toggleClearBtn();
        ui.clearStatus();
      });
    }
    if (els.toolbar) {
      els.toolbar.addEventListener('click', resetToolbarTimer);
      els.toolbar.addEventListener('touchstart', resetToolbarTimer, { passive: true });
      els.toolbar.addEventListener('touchmove', resetToolbarTimer, { passive: true });
      els.toolbar.addEventListener('mouseenter', () => {
        if (!isMobileSheetLayout()) els.toolbar.classList.remove('hidden-bar');
        if (typeof window !== 'undefined' && window.clearTimeout) window.clearTimeout(state.toolbarTimer);
      });
      els.toolbar.addEventListener('mouseleave', resetToolbarTimer);
      els.toolbar.addEventListener('focusin', () => {
        if (!isMobileSheetLayout()) els.toolbar.classList.remove('hidden-bar');
        if (typeof window !== 'undefined' && window.clearTimeout) window.clearTimeout(state.toolbarTimer);
      });
      els.toolbar.addEventListener('focusout', resetToolbarTimer);
    }
    if (typeof document !== 'undefined') {
      document.addEventListener('mousemove', event => {
        if (!els.readerView || !els.readerView.classList.contains('active') || isMobileSheetLayout()) return;
        if (typeof event.clientY === 'number' && event.clientY <= 80 && els.toolbar && els.toolbar.classList.contains('hidden-bar')) {
          resetToolbarTimer();
        }
      }, { passive: true });
      document.addEventListener('click', event => {
        if (isOutsideReaderControls(event.target)) resetToolbarTimer();
      });
      document.addEventListener('touchstart', event => {
        if (isOutsideReaderControls(event.target)) resetToolbarTimer();
      }, { passive: true });
      document.addEventListener('scroll', () => {
        if (els.readerView && els.readerView.classList.contains('active') && els.toolbar && els.toolbar.contains(document.activeElement)) resetToolbarTimer();
      }, { passive: true });
      document.addEventListener('keydown', event => {
        if (!els.readerView || !els.readerView.classList.contains('active')) return;
        if (event.key === 'Escape') {
          if (els.toolbar && els.toolbar.classList.contains('expanded')) collapseMobileSheet();
          else goBack();
        }
        const settings = getSettings();
        if (event.key === 'ArrowRight' && settings && settings.canUseGlobalPresetShortcut(event)) {
          event.preventDefault();
          settings.nextPreset();
        }
        if (event.key === 'ArrowLeft' && settings && settings.canUseGlobalPresetShortcut(event)) {
          event.preventDefault();
          settings.prevPreset();
        }
      });
    }
    if (els.mobileFab) els.mobileFab.addEventListener('click', toggleMobileSheet);
    if (els.sheetBackdrop) els.sheetBackdrop.addEventListener('click', collapseMobileSheet);
    if (els.bottomSheetHandle) els.bottomSheetHandle.addEventListener('click', collapseMobileSheet);
    if (typeof window !== 'undefined') {
      window.addEventListener('scroll', updateReadingProgress, { passive: true });
      window.addEventListener('resize', updateMarginOnResize);
    }
  }

  return {
    bindEvents,
    cancelPendingRender: options => cancelPendingRender(context, options),
    collapseMobileSheet,
    enterReader,
    expandMobileSheet,
    goBack,
    isMobileSheetLayout,
    loadFromPaste,
    loadTextFlow,
    renderTextAsync,
    resetToolbarTimer,
    toggleClearBtn,
    toggleMobileSheet,
    updateMarginOnResize
  };
}
