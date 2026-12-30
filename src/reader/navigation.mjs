export function createReaderNavigation(context, { ui, getSettings }) {
  const { els, state, runtime } = context;
  let sheetFocusTrapListener = null;

  function isMobileSheetLayout() {
    return typeof window !== 'undefined' && window.matchMedia && window.matchMedia('(max-width: 640px)').matches;
  }

  function resetToolbarTimer() {
    if (!els.toolbar) return;
    if (isMobileSheetLayout()) {
      if (typeof window !== 'undefined' && window.clearTimeout) window.clearTimeout(state.toolbarTimer);
      ui.setContainerFocusable(els.toolbar, els.toolbar.classList.contains('expanded'));
      return;
    }
    els.toolbar.classList.remove('hidden-bar');
    ui.setContainerFocusable(els.toolbar, true);
    if (typeof window !== 'undefined' && window.clearTimeout) {
      window.clearTimeout(state.toolbarTimer);
      state.toolbarTimer = window.setTimeout(() => {
        if (typeof document !== 'undefined' && els.toolbar.contains(document.activeElement)) return;
        els.toolbar.classList.add('hidden-bar');
      }, 3500);
    }
  }

  function toggleMobileSheet() {
    if (!els.toolbar) return;
    if (els.toolbar.classList.contains('expanded')) collapseMobileSheet();
    else expandMobileSheet();
  }

  function expandMobileSheet() {
    runtime.reader.lastActiveElement = typeof document !== 'undefined' ? document.activeElement : null;
    if (els.toolbar) {
      els.toolbar.classList.add('expanded');
      if (typeof els.toolbar.setAttribute === 'function') {
        els.toolbar.setAttribute('role', 'dialog');
        els.toolbar.setAttribute('aria-modal', 'true');
        els.toolbar.setAttribute('aria-label', 'Reading Settings');
      }
    }
    if (els.sheetBackdrop) els.sheetBackdrop.classList.add('show');
    ui.setContainerFocusable(els.toolbar, true);
    if (isMobileSheetLayout() && typeof document !== 'undefined' && document.body) {
      document.body.classList.add('mobile-sheet-active');
      if (els.toolbar) els.toolbar.scrollTop = 0;
    }
    if (els.mobileFab) {
      els.mobileFab.classList.add('active');
      if (typeof els.mobileFab.setAttribute === 'function') {
        els.mobileFab.setAttribute('aria-label', 'Close Reading Settings');
        els.mobileFab.setAttribute('aria-expanded', 'true');
      }
    }

    if (els.toolbar && typeof els.toolbar.querySelectorAll === 'function') {
      const focusableSelector = 'button:not([disabled]):not([tabindex="-1"]), [href]:not([tabindex="-1"]), input:not([disabled]):not([tabindex="-1"]), select:not([disabled]):not([tabindex="-1"]), textarea:not([disabled]):not([tabindex="-1"]), [tabindex]:not([tabindex="-1"])';
      const focusableElements = Array.from(els.toolbar.querySelectorAll(focusableSelector));
      if (focusableElements.length > 0) {
        try { focusableElements[0].focus(); } catch (_err) {}
      }

      if (!sheetFocusTrapListener) {
        sheetFocusTrapListener = event => {
          if (!els.toolbar || !els.toolbar.classList.contains('expanded')) return;
          if (event.key !== 'Tab') return;
          const focusables = Array.from(els.toolbar.querySelectorAll(focusableSelector))
            .filter(el => el.offsetParent !== null);
          if (!focusables.length) return;
          const first = focusables[0];
          const last = focusables[focusables.length - 1];
          if (event.shiftKey) {
            if (document.activeElement === first || !els.toolbar.contains(document.activeElement)) {
              event.preventDefault();
              last.focus();
            }
          } else if (document.activeElement === last || !els.toolbar.contains(document.activeElement)) {
            event.preventDefault();
            first.focus();
          }
        };
        if (typeof els.toolbar.addEventListener === 'function') {
          els.toolbar.addEventListener('keydown', sheetFocusTrapListener);
        }
      }
    }
  }

  function collapseMobileSheet({ restoreFocus = true } = {}) {
    const wasExpanded = Boolean(els.toolbar && els.toolbar.classList.contains('expanded'));
    if (els.toolbar) {
      els.toolbar.classList.remove('expanded');
      if (typeof els.toolbar.removeAttribute === 'function') {
        els.toolbar.removeAttribute('aria-modal');
        els.toolbar.removeAttribute('role');
        els.toolbar.removeAttribute('aria-label');
      }
      if (sheetFocusTrapListener && typeof els.toolbar.removeEventListener === 'function') {
        els.toolbar.removeEventListener('keydown', sheetFocusTrapListener);
        sheetFocusTrapListener = null;
      }
    }
    if (els.sheetBackdrop) els.sheetBackdrop.classList.remove('show');
    ui.setContainerFocusable(els.toolbar, !isMobileSheetLayout());
    if (typeof document !== 'undefined' && document.body) {
      document.body.classList.remove('mobile-sheet-active');
    }
    if (els.toolbar) els.toolbar.scrollTop = 0;
    if (els.mobileFab) {
      els.mobileFab.classList.remove('active');
      if (typeof els.mobileFab.setAttribute === 'function') {
        els.mobileFab.setAttribute('aria-label', 'Open Reading Settings');
        els.mobileFab.setAttribute('aria-expanded', 'false');
      }
      if (wasExpanded && restoreFocus) {
        const targetFocus = (runtime.reader.lastActiveElement && typeof document !== 'undefined' && document.contains(runtime.reader.lastActiveElement))
          ? runtime.reader.lastActiveElement
          : els.mobileFab;
        try { targetFocus.focus(); } catch (_err) {}
      }
    }
    const settings = getSettings();
    if (settings) settings.resetSettingsSections();
  }

  function reconcileLayoutOnResize() {
    if (!els.readerView || !els.readerView.classList.contains('active') || !els.toolbar) return;
    if (isMobileSheetLayout()) {
      if (typeof window !== 'undefined' && window.clearTimeout) window.clearTimeout(state.toolbarTimer);
      els.toolbar.classList.remove('hidden-bar');
      ui.setContainerFocusable(els.toolbar, els.toolbar.classList.contains('expanded'));
      return;
    }
    if (els.toolbar.classList.contains('expanded')) {
      collapseMobileSheet({ restoreFocus: false });
    }
    els.toolbar.classList.remove('hidden-bar');
    ui.setContainerFocusable(els.toolbar, true);
    resetToolbarTimer();
  }

  return {
    collapseMobileSheet,
    expandMobileSheet,
    isMobileSheetLayout,
    reconcileLayoutOnResize,
    resetToolbarTimer,
    toggleMobileSheet
  };
}
