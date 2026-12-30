import { DEFAULT_TYPOGRAPHY, EDITORIAL_FONT, VALID_SIZES } from '../themes/presets.mjs';
import { clampNumber } from '../core/utils.mjs';

export function createTypography(context, { onResetToolbarTimer }) {
  const { els } = context;

  function applyEditorialFont() {
    if (typeof document !== 'undefined' && document.documentElement?.style) {
      document.documentElement.style.setProperty('--body-font', EDITORIAL_FONT.family);
      document.documentElement.style.setProperty('--heading-weight', EDITORIAL_FONT.weight);
    }
  }

  function setSize(size) {
    if (!els.readerContent) return;
    const nextSize = VALID_SIZES.has(size) ? size : 'medium';
    if (els.readerContent.classList) {
      els.readerContent.classList.remove('fs-small', 'fs-medium', 'fs-large', 'fs-xl');
      els.readerContent.classList.add(`fs-${nextSize}`);
    }
    if (els.sizeButtons) {
      els.sizeButtons.forEach(button => {
        const active = button.getAttribute('data-size') === nextSize;
        button.classList.toggle('active', active);
        button.setAttribute('aria-pressed', active ? 'true' : 'false');
      });
    }
  }

  function setLineHeight(value) {
    if (!els.lineHeightInput) return;
    const next = clampNumber(value, 1.8, 1.4, 2.6);
    els.lineHeightInput.value = next;
    if (els.lineHeightVal) els.lineHeightVal.textContent = next.toFixed(2);
    if (els.readerContent) els.readerContent.style.lineHeight = next;
  }

  function setLetterSpacing(value) {
    if (!els.letterSpacingInput) return;
    const next = clampNumber(value, -0.01, -0.03, 0.15);
    els.letterSpacingInput.value = next;
    if (els.letterSpacingVal) els.letterSpacingVal.textContent = next.toFixed(3).replace(/0$/, '');
    if (els.readerContent) els.readerContent.style.letterSpacing = `${next}em`;
  }

  function updateMarginStyle(value) {
    if (!els.readerContent) return;
    const clamped = clampNumber(value, 24, 12, 80);
    const isMobileViewport = typeof window !== 'undefined' && window.innerWidth <= 640;
    const padding = isMobileViewport ? Math.min(clamped, 48) : clamped;
    if (els.marginVal) els.marginVal.textContent = `${Math.round(padding)}px`;
    els.readerContent.style.paddingLeft = `${padding}px`;
    els.readerContent.style.paddingRight = `${padding}px`;
  }

  function resetTypography(options = {}) {
    applyEditorialFont();
    setSize(DEFAULT_TYPOGRAPHY.size);
    setLineHeight(DEFAULT_TYPOGRAPHY.lineHeight);
    setLetterSpacing(DEFAULT_TYPOGRAPHY.letterSpacing);
    if (els.marginInput) els.marginInput.value = DEFAULT_TYPOGRAPHY.margin;
    updateMarginStyle(DEFAULT_TYPOGRAPHY.margin);
    if (els.readerContent && els.readerContent.style) {
      els.readerContent.style.maxWidth = `${DEFAULT_TYPOGRAPHY.maxWidth}px`;
    }
    if (options.resetTimer !== false) onResetToolbarTimer();
  }

  return {
    resetTypography,
    setLetterSpacing,
    setLineHeight,
    setSize,
    updateMarginStyle
  };
}
