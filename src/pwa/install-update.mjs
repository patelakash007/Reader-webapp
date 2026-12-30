export function createInstallUpdate(context, { ui }) {
  const { els } = context;
  let deferredInstallPrompt = null;
  let waitingWorker = null;
  let reloadingForUpdate = false;

  function showUpdateBanner(worker = null) {
    if (worker) waitingWorker = worker;
    if (els.updateBanner) els.updateBanner.hidden = false;
  }

  function hideUpdateBanner() {
    if (els.updateBanner) els.updateBanner.hidden = true;
  }

  function reloadPageOnce() {
    if (reloadingForUpdate) return;
    reloadingForUpdate = true;
    if (typeof window !== 'undefined' && window.location && typeof window.location.reload === 'function') {
      window.location.reload();
    }
  }

  function applyPendingUpdate() {
    hideUpdateBanner();
    const worker = waitingWorker;
    waitingWorker = null;

    if (worker && typeof worker.postMessage === 'function') {
      const hasSwEvents = typeof navigator !== 'undefined'
        && navigator.serviceWorker
        && typeof navigator.serviceWorker.addEventListener === 'function';

      if (hasSwEvents) {
        let fallbackTimer = null;
        const onControllerChange = () => {
          if (fallbackTimer) clearTimeout(fallbackTimer);
          reloadPageOnce();
        };
        navigator.serviceWorker.addEventListener('controllerchange', onControllerChange, { once: true });
        if (typeof setTimeout === 'function') {
          fallbackTimer = setTimeout(() => {
            if (typeof navigator.serviceWorker.removeEventListener === 'function') {
              navigator.serviceWorker.removeEventListener('controllerchange', onControllerChange);
            }
            reloadPageOnce();
          }, 1500);
        }
        try {
          worker.postMessage({ type: 'SKIP_WAITING' });
          return;
        } catch (_err) {
          if (fallbackTimer) clearTimeout(fallbackTimer);
          if (typeof navigator.serviceWorker.removeEventListener === 'function') {
            navigator.serviceWorker.removeEventListener('controllerchange', onControllerChange);
          }
          // Fall through to direct reload if messaging fails.
        }
      } else {
        try {
          worker.postMessage({ type: 'SKIP_WAITING' });
        } catch (_err) {
          // Reload directly if messaging fails.
        }
      }
    }

    reloadPageOnce();
  }

  function registerServiceWorker() {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return;

    const hadController = Boolean(navigator.serviceWorker.controller);
    let updateShown = false;

    const notifyUpdateOnce = worker => {
      if (updateShown) return;
      updateShown = true;
      showUpdateBanner(worker);
    };

    if (typeof navigator.serviceWorker.addEventListener === 'function') {
      navigator.serviceWorker.addEventListener('controllerchange', () => {
        if (hadController && !reloadingForUpdate) notifyUpdateOnce(null);
      });
    }

    const trackRegistration = registration => {
      if (!registration) return;
      if (registration.waiting && hadController) {
        notifyUpdateOnce(registration.waiting);
      }
      if (typeof registration.addEventListener === 'function') {
        registration.addEventListener('updatefound', () => {
          const installing = registration.installing;
          if (!installing || typeof installing.addEventListener !== 'function') return;
          installing.addEventListener('statechange', () => {
            if (installing.state === 'installed' && navigator.serviceWorker.controller) {
              notifyUpdateOnce(registration.waiting || installing);
            }
          });
        });
      }
    };

    const register = () => {
      navigator.serviceWorker.register('./sw.js', { updateViaCache: 'none' })
        .then(trackRegistration)
        .catch(err => {
          console.warn('Service worker registration failed.', err);
        });
    };

    if (typeof document !== 'undefined' && document.readyState === 'complete') register();
    else if (typeof window !== 'undefined') window.addEventListener('load', register, { once: true });
  }

  function setInstallButtonVisible(visible) {
    if (els.installBtn) els.installBtn.hidden = !visible;
  }

  async function triggerInstallPrompt() {
    if (!deferredInstallPrompt) return;
    const promptEvent = deferredInstallPrompt;
    deferredInstallPrompt = null;
    try {
      await promptEvent.prompt();
      const choice = await promptEvent.userChoice;
      setInstallButtonVisible(false);
      if (choice && choice.outcome === 'accepted') {
        ui.showStatus('Installing Reader...', 'success');
      }
    } catch (_err) {
      setInstallButtonVisible(false);
    }
  }

  function bindEvents() {
    if (els.installBtn) els.installBtn.addEventListener('click', triggerInstallPrompt);
    if (els.updateRefreshBtn) els.updateRefreshBtn.addEventListener('click', applyPendingUpdate);
    if (els.updateDismissBtn) els.updateDismissBtn.addEventListener('click', hideUpdateBanner);

    if (typeof window !== 'undefined') {
      window.addEventListener('beforeinstallprompt', event => {
        event.preventDefault();
        deferredInstallPrompt = event;
        setInstallButtonVisible(true);
      });

      window.addEventListener('appinstalled', () => {
        deferredInstallPrompt = null;
        setInstallButtonVisible(false);
        ui.showStatus('Reader installed on your device.', 'success');
      });
    }
  }

  return {
    applyPendingUpdate,
    bindEvents,
    hideUpdateBanner,
    registerServiceWorker,
    showUpdateBanner
  };
}
