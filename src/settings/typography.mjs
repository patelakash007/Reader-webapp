import { DEFAULT_TYPOGRAPHY, VALID_FONTS, VALID_SIZES, fontMap } from '../themes/presets.mjs';
import { clampNumber } from '../core/utils.mjs';

export function createTypography(context, { onResetToolbarTimer }) {
  const { els } = context;

  function setFont(font) {
    const nextFont = VALID_FONTS.has(font) ? font : 'editorial';
    const config = fontMap[nextFont];
    if (!config) return;
    if (typeof document !== 'undefined' && document.documentElement?.style) {
      document.documentElement.style.setProperty('--body-font', config.family);
      document.documentElement.style.setProperty('--heading-weight', config.weight);
    }
  }

  function setSize(size) {
    if (!els.readerContent) return;
    const nextSize = VALID_SIZES.has(size) ? size : 'medium';
    if (els.readerContent.classList) {
      els.readerContent.classList.remove('fs-small', 'fs-medium', 'fs-large', 'fs-xl');
      els.readerContent.classList.add(`fs-${nextSize}`);
    }
    if (typeof document !== 'undefined' && typeof document.querySelectorAll === 'function') {
      document.querySelectorAll('[data-size]').forEach(button => {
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
    if (els.letterSpacingVal) els.letterSpacingVal.textContent = `${next}`;
    if (els.readerContent) els.readerContent.style.letterSpacing = `${next}em`;
  }

  function updateMarginStyle(value) {
    if (!els.readerContent) return;
    const clamped = clampNumber(value, 24, 12, 80);
    if (els.marginVal) els.marginVal.textContent = `${Math.round(clamped)}px`;
    let padding = clamped;
    if (typeof window !== 'undefined' && window.innerWidth <= 640) padding = Math.min(padding, 24);
    els.readerContent.style.paddingLeft = `${padding}px`;
    els.readerContent.style.paddingRight = `${padding}px`;
  }

  function setMaxWidth(maxWidth) {
    if (!els.readerContent || !els.readerContent.style) return;
    const safeWidth = clampNumber(maxWidth, 680, 540, 820);
    els.readerContent.style.maxWidth = `${Math.round(safeWidth)}px`;
  }

  function applyDefaults() {
    setFont(DEFAULT_TYPOGRAPHY.font);
    setSize(DEFAULT_TYPOGRAPHY.size);
    setLineHeight(DEFAULT_TYPOGRAPHY.lineHeight);
    setLetterSpacing(DEFAULT_TYPOGRAPHY.letterSpacing);
    if (els.marginInput) els.marginInput.value = DEFAULT_TYPOGRAPHY.margin;
    updateMarginStyle(DEFAULT_TYPOGRAPHY.margin);
    setMaxWidth(DEFAULT_TYPOGRAPHY.maxWidth);
  }

  function resetTypography() {
    applyDefaults();
    onResetToolbarTimer();
  }

  return {
    resetTypography,
    setFont,
    setLetterSpacing,
    setLineHeight,
    setMaxWidth,
    setSize,
    updateMarginStyle
  };
}
