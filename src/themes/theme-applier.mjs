import { VALID_THEMES, darkPresets, lightPresets, textColorMap } from './presets.mjs';
import { clampIndex } from '../core/utils.mjs';

export function createThemeApplier(context) {
  const { els, state } = context;

  function getPresets() {
    return state.currentMode === 'dark' ? darkPresets : lightPresets;
  }

  function setTheme(theme) {
    const nextTheme = VALID_THEMES.has(theme) ? theme : 'linen';
    if (typeof document !== 'undefined' && document.body?.classList) {
      Array.from(document.body.classList)
        .filter(className => className.startsWith('theme-'))
        .forEach(className => document.body.classList.remove(className));
      document.body.classList.add(`theme-${nextTheme}`);
    }
  }

  function updateThemeColorMeta(color) {
    if (!color || typeof document === 'undefined' || typeof document.querySelector !== 'function') return;
    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', color);
  }

  function applyTextColor(color = state.currentTextColor) {
    if (!els.readerContent) return;
    const modeColors = textColorMap[state.currentMode] || textColorMap.light;
    const value = modeColors[color] || '';
    if (value) els.readerContent.style.setProperty('--reader-text-color', value);
    else els.readerContent.style.removeProperty('--reader-text-color');
  }

  function setTextColor(color) {
    state.currentTextColor = color || 'default';
    applyTextColor(state.currentTextColor);
  }

  function applyPresetColors(index) {
    const list = getPresets();
    const safeIndex = clampIndex(index, list.length);
    const preset = list[safeIndex];
    if (!preset) return null;
    state.currentPresetIndex = safeIndex;
    setTheme(preset.theme);
    setTextColor(preset.color);
    if (preset.swatch && preset.swatch.bg) updateThemeColorMeta(preset.swatch.bg);
    return { index: safeIndex, preset };
  }

  return {
    applyPresetColors,
    applyTextColor,
    getPresets,
    setTextColor,
    setTheme
  };
}
