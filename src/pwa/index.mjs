import { createInstallUpdate } from './install-update.mjs';
import { createShareAndFiles } from './share-and-files.mjs';

export {
  MAX_RAW_FILE_BYTES,
  SUPPORTED_FILE_EXTENSIONS,
  extractSharedTextFromSearch,
  isSupportedReaderFile,
  readLocalReaderFile
} from './share-and-files.mjs';

export function createPwaController(context, { ui, reader }) {
  const installUpdate = createInstallUpdate(context, { ui });
  const shareAndFiles = createShareAndFiles(context, { ui, reader });
  let initialized = false;

  function bindEvents() {
    if (initialized) return;
    initialized = true;
    installUpdate.bindEvents();
    shareAndFiles.bindEvents();
  }

  return {
    applyPendingUpdate: installUpdate.applyPendingUpdate,
    bindEvents,
    consumeSharedLaunch: shareAndFiles.consumeSharedLaunch,
    hideUpdateBanner: installUpdate.hideUpdateBanner,
    openLocalFile: shareAndFiles.openLocalFile,
    pasteAndRead: shareAndFiles.pasteAndRead,
    registerServiceWorker: installUpdate.registerServiceWorker,
    showUpdateBanner: installUpdate.showUpdateBanner
  };
}
