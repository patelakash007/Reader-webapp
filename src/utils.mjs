export function escapeHtml(text) {
  if (typeof text !== 'string') return '';
  const len = text.length;
  let result = '';
  let lastIndex = 0;
  for (let i = 0; i < len; i += 1) {
    const code = text.charCodeAt(i);
    let replacement;
    if (code === 38) replacement = '&amp;';
    else if (code === 60) replacement = '&lt;';
    else if (code === 62) replacement = '&gt;';
    else if (code === 34) replacement = '&quot;';
    else if (code === 39) replacement = '&#039;';
    else continue;
    if (lastIndex !== i) result += text.slice(lastIndex, i);
    result += replacement;
    lastIndex = i + 1;
  }
  if (lastIndex === 0) return text;
  if (lastIndex < len) result += text.slice(lastIndex);
  return result;
}

export function hasTextContent(text) {
  if (typeof text !== 'string') return false;
  const len = text.length;
  for (let i = 0; i < len; i += 1) {
    const code = text.charCodeAt(i);
    if (code > 32 && code !== 160) return true;
    if (code !== 32 && code !== 10 && code !== 13 && code !== 9 && code !== 12 && code !== 11 && code !== 160) return true;
  }
  return false;
}

export function formatError(err) {
  return err && err.message ? err.message : 'Unknown error';
}

export function clampNumber(value, fallback, min, max) {
  const parsed = Number.parseFloat(value);
  if (!Number.isFinite(parsed)) return fallback;
  return Math.min(Math.max(parsed, min), max);
}

export function clampIndex(index, length) {
  const parsed = Number.parseInt(index, 10);
  if (!Number.isFinite(parsed)) return 0;
  return Math.min(Math.max(parsed, 0), Math.max(length - 1, 0));
}

export function getElementTarget(target) {
  if (!target) return null;
  if (typeof Element !== 'undefined' && target instanceof Element) return target;
  if (typeof Node !== 'undefined' && target instanceof Node) {
    return target.nodeType === 1 ? target : target.parentElement;
  }
  return (target.nodeType === 1 || typeof target.closest === 'function') ? target : null;
}

export function getScrollTop() {
  if (typeof window === 'undefined') return 0;
  return window.pageYOffset || (typeof document !== 'undefined' && (document.documentElement?.scrollTop || document.body?.scrollTop)) || 0;
}

export function isMobileDevice() {
  if (typeof window === 'undefined' || typeof navigator === 'undefined') return false;
  const hasTouch = (navigator.maxTouchPoints || 0) > 0 || 'ontouchstart' in window;
  if (!hasTouch) return false;
  const hasHover = window.matchMedia && window.matchMedia('(hover: hover)').matches;
  const hasFinePointer = window.matchMedia && window.matchMedia('(pointer: fine)').matches;
  if (hasHover && hasFinePointer) return false;
  const isCoarse = window.matchMedia && window.matchMedia('(pointer: coarse)').matches;
  if (isCoarse && !hasFinePointer) return true;
  return !hasHover;
}


export function getDoc(context) {
  return (context && context.doc) || (typeof document !== 'undefined' ? document : null);
}

export function isListenSectionOpen(context) {
  const els = context && context.els;
  const doc = getDoc(context);
  const listenSection = Array.isArray(els?.settingsSections)
    ? els.settingsSections.find(section => section && typeof section.getAttribute === 'function' && section.getAttribute('data-settings-section') === 'listen')
    : (doc && typeof doc.querySelector === 'function'
      ? doc.querySelector('[data-settings-section="listen"]')
      : null);
  return Boolean(listenSection && listenSection.classList && listenSection.classList.contains('is-open'));
}

export function cancelPendingRender(context, options = {}) {
  context.runtime.reader.activeRenderId += 1;
  context.runtime.reader.flushRender = null;
  if (options.clearContent && context.els.readerContent) {
    context.els.readerContent.textContent = '';
  }
}
