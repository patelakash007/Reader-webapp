import { getElementTarget } from '../core/utils.mjs';
import { createThemeApplier } from '../themes/theme-applier.mjs';
import { createPresetCarousel } from '../themes/carousel.mjs';
import { createTypography } from './typography.mjs';
import { createSettingsDrawer } from './drawer.mjs';

export function createSettings(context, { onResetToolbarTimer }) {
  const { els, state } = context;
  let initialized = false;

  const themeApplier = createThemeApplier(context);
  const { applyPresetColors, applyTextColor, getPresets } = themeApplier;

  const carousel = createPresetCarousel(context, {
    getPresets,
    applyPreset: (...args) => applyPreset(...args),
    setMode: (...args) => setMode(...args)
  });

  const typography = createTypography(context, { onResetToolbarTimer });
  const drawer = createSettingsDrawer(context, {
    onResetToolbarTimer,
    updateThemeSettingsSummary: carousel.updateThemeSettingsSummary
  });

  function applyPreset(index, options = {}) {
    const applied = applyPresetColors(index);
    if (!applied) return;
    carousel.setTrackPosition(applied.index, options.animate !== false);
    carousel.updateDots();
    carousel.updatePresetA11y();
    if (options.resetTimer !== false) onResetToolbarTimer();
  }

  function setMode(mode, options = {}) {
    state.currentMode = mode === 'dark' ? 'dark' : 'light';
    if (els.modeLight) {
      els.modeLight.classList.toggle('active', state.currentMode === 'light');
      els.modeLight.setAttribute('aria-pressed', state.currentMode === 'light' ? 'true' : 'false');
    }
    if (els.modeDark) {
      els.modeDark.classList.toggle('active', state.currentMode === 'dark');
      els.modeDark.setAttribute('aria-pressed', state.currentMode === 'dark' ? 'true' : 'false');
    }
    const selectedIndex = options.presetIndex === undefined ? 0 : options.presetIndex;
    carousel.buildPresetCarousel(selectedIndex);
    applyPreset(state.currentPresetIndex, { animate: false, resetTimer: options.resetTimer });
  }

  function bindEvents() {
    if (initialized) return;
    initialized = true;
    if (els.modeLight) els.modeLight.addEventListener('click', () => setMode('light'));
    if (els.modeDark) els.modeDark.addEventListener('click', () => setMode('dark'));
    if (typeof document !== 'undefined' && typeof document.querySelectorAll === 'function') {
      document.querySelectorAll('[data-size]').forEach(button => {
        button.addEventListener('click', () => typography.setSize(button.getAttribute('data-size')));
      });
    }
    if (els.arrowLeft) els.arrowLeft.addEventListener('click', carousel.prevPreset);
    if (els.arrowRight) els.arrowRight.addEventListener('click', carousel.nextPreset);
    if (els.settingsSectionToggles) {
      els.settingsSectionToggles.forEach(toggle => {
        toggle.addEventListener('click', () => drawer.toggleSettingsSection(toggle.closest('[data-settings-section]')));
      });
    }
    if (els.presetWindow) {
      els.presetWindow.addEventListener('touchstart', event => {
        if (event.touches.length === 1 && carousel.canStartCarouselDrag(event.target)) {
          carousel.startCarouselDrag(event.touches[0].clientX);
        }
      }, { passive: true });
      els.presetWindow.addEventListener('touchmove', event => {
        if (state.isDraggingCarousel) state.dragCurrentX = event.touches[0].clientX;
      }, { passive: true });
      els.presetWindow.addEventListener('touchend', carousel.endCarouselDrag, { passive: true });
      els.presetWindow.addEventListener('mousedown', event => {
        if (carousel.canStartCarouselDrag(event.target)) carousel.startCarouselDrag(event.clientX);
      });
      els.presetWindow.addEventListener('click', event => {
        if (carousel.hasSelectedText() || state.isDraggingCarousel) return;
        if (state.lastCarouselDragDistance > 5) {
          state.lastCarouselDragDistance = 0;
          return;
        }
        const target = getElementTarget(event.target);
        if (target && target.closest('a, button, input, select, textarea')) return;
        const card = target ? target.closest('.preset-card') : null;
        if (card) applyPreset(card.getAttribute('data-index'));
      });
      els.presetWindow.addEventListener('keydown', event => {
        if (event.key === 'ArrowRight') {
          event.preventDefault();
          carousel.nextPreset();
        } else if (event.key === 'ArrowLeft') {
          event.preventDefault();
          carousel.prevPreset();
        } else if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          applyPreset(state.currentPresetIndex);
        }
      });
    }
    window.addEventListener('mousemove', event => {
      if (state.isDraggingCarousel) state.dragCurrentX = event.clientX;
    });
    window.addEventListener('mouseup', carousel.endCarouselDrag);
    if (els.readerView) carousel.attachGestureArea(els.readerView);
    else if (els.readerContent) carousel.attachGestureArea(els.readerContent);

    if (els.lineHeightInput) els.lineHeightInput.addEventListener('input', () => typography.setLineHeight(els.lineHeightInput.value));
    if (els.letterSpacingInput) els.letterSpacingInput.addEventListener('input', () => typography.setLetterSpacing(els.letterSpacingInput.value));
    if (els.marginInput) els.marginInput.addEventListener('input', () => typography.updateMarginStyle(els.marginInput.value));
    if (els.resetTextBtn) els.resetTextBtn.addEventListener('click', typography.resetTypography);

    if (els.voiceRateInput) {
      els.voiceRateInput.addEventListener('input', () => drawer.syncSpeedChips(els.voiceRateInput.value));
      els.voiceRateInput.addEventListener('change', () => drawer.syncSpeedChips(els.voiceRateInput.value));
    }
    if (els.speedChips) {
      els.speedChips.forEach(chip => {
        chip.addEventListener('click', () => {
          const speed = chip.getAttribute('data-speed');
          if (!els.voiceRateInput || !speed) return;
          els.voiceRateInput.value = speed;
          drawer.syncSpeedChips(speed);
          if (typeof Event === 'function') {
            els.voiceRateInput.dispatchEvent(new Event('input', { bubbles: true }));
            els.voiceRateInput.dispatchEvent(new Event('change', { bubbles: true }));
          }
          onResetToolbarTimer();
        });
      });
    }
    if (els.audioSpeedBtn) {
      els.audioSpeedBtn.addEventListener('click', () => {
        if (els.voiceRateInput) drawer.syncSpeedChips(els.voiceRateInput.value);
      });
    }
  }

  return {
    applyPreset,
    applyTextColor,
    attachGestureArea: carousel.attachGestureArea,
    bindEvents,
    buildPresetCarousel: carousel.buildPresetCarousel,
    canUseGlobalPresetShortcut: carousel.canUseGlobalPresetShortcut,
    getPresets,
    nextPreset: carousel.nextPreset,
    prevPreset: carousel.prevPreset,
    resetSettingsSections: drawer.resetSettingsSections,
    resetTypography: typography.resetTypography,
    setLetterSpacing: typography.setLetterSpacing,
    setLineHeight: typography.setLineHeight,
    setMode,
    setSize: typography.setSize,
    syncSpeedChips: drawer.syncSpeedChips,
    updateMarginStyle: typography.updateMarginStyle,
    updateThemeSettingsSummary: carousel.updateThemeSettingsSummary
  };
}
