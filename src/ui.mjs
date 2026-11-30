import { getDoc } from './utils.mjs';

export function createUI(context) {
  const { els, state } = context;
  let announceTimer = null;
  let cachedLiveAnnouncer = null;
  const focusableState = new WeakMap();

  function updateStatusTarget(target, message, type) {
    if (!target) return;
    const baseClass = target === els.readerStatusMessage ? 'status-message reader-status-message' : 'status-message';
    const nextText = message || '';
    const nextClass = message ? `${baseClass} show ${type}` : baseClass;
    if (target.textContent !== nextText) target.textContent = nextText;
    if (target.className !== nextClass) target.className = nextClass;
  }

  function clearStatus() {
    if (typeof window !== 'undefined' && window.clearTimeout && state.statusTimer !== null) {
      window.clearTimeout(state.statusTimer);
      state.statusTimer = null;
    }
    updateStatusTarget(els.statusMessage, '', 'info');
    updateStatusTarget(els.readerStatusMessage, '', 'info');
  }

  function showStatus(message, type = 'info') {
    if (!els.statusMessage && !els.readerStatusMessage) return;
    if (!message) {
      clearStatus();
      return;
    }
    const isReaderActive = Boolean(els.readerView && els.readerView.classList && els.readerView.classList.contains('active'));
    const activeTarget = isReaderActive
      ? (els.readerStatusMessage || els.statusMessage)
      : (els.statusMessage || els.readerStatusMessage);
    const inactiveTarget = activeTarget === els.readerStatusMessage ? els.statusMessage : els.readerStatusMessage;
    updateStatusTarget(inactiveTarget, '', 'info');
    updateStatusTarget(activeTarget, message, type);
    if (typeof window !== 'undefined' && window.clearTimeout) {
      window.clearTimeout(state.statusTimer);
      state.statusTimer = window.setTimeout(clearStatus, 4500);
    }
  }

  function showLoader(message = 'Loading text...') {
    if (els.loader && els.loaderText) {
      els.loaderText.textContent = message;
      els.loader.classList.add('active');
    }
  }

  function hideLoader() {
    if (els.loader) els.loader.classList.remove('active');
  }

  function announceLive(msg) {
    const doc = getDoc(context);
    if (!doc || !doc.body) return;
    let live = cachedLiveAnnouncer;
    if (!live || (typeof doc.contains === 'function' && !doc.contains(live))) {
      live = doc.getElementById('liveAnnouncer');
      if (!live) {
        live = doc.createElement('div');
        live.id = 'liveAnnouncer';
        live.className = 'sr-only';
        live.setAttribute('aria-live', 'polite');
        doc.body.appendChild(live);
      }
      cachedLiveAnnouncer = live;
    }
    if (announceTimer !== null) {
      clearTimeout(announceTimer);
      announceTimer = null;
    }
    live.textContent = '';
    announceTimer = setTimeout(() => {
      announceTimer = null;
      live.textContent = msg;
    }, 50);
  }

  function setContainerFocusable(container, enabled) {
    if (!container) return;
    const desired = Boolean(enabled);
    if (
      focusableState.get(container) === desired &&
      (!('inert' in container) || container.inert === !desired)
    ) {
      return;
    }
    focusableState.set(container, desired);
    if ('inert' in container) {
      container.inert = !desired;
    }
    if (container === els.toolbar) {
      if (desired && typeof container.removeAttribute === 'function') {
        container.removeAttribute('aria-hidden');
      } else if (!desired && typeof container.setAttribute === 'function') {
        container.setAttribute('aria-hidden', 'true');
      }
    }
    if (typeof container.querySelectorAll !== 'function') return;
    const controls = container.querySelectorAll('a[href], button, input, select, textarea, [tabindex]');
    for (let i = 0; i < controls.length; i += 1) {
      const element = controls[i];
      if (desired) {
        if (element.dataset.savedTabindex !== undefined) {
          const previous = element.dataset.savedTabindex;
          if (previous) element.setAttribute('tabindex', previous);
          else element.removeAttribute('tabindex');
          delete element.dataset.savedTabindex;
        }
        continue;
      }

      if (element.dataset.savedTabindex === undefined) {
        element.dataset.savedTabindex = element.hasAttribute('tabindex') ? element.getAttribute('tabindex') : '';
      }
      element.setAttribute('tabindex', '-1');
    }
  }

  return {
    announceLive,
    clearStatus,
    hideLoader,
    setContainerFocusable,
    showLoader,
    showStatus
  };
}
