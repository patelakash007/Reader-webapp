import { createChunkedMarkdownStream } from './markdown-parser.mjs';
import { formatError } from './utils.mjs';

const STREAM_THRESHOLD = 30_000;
const CHUNK_WRAP_THRESHOLD = 10_000;
const FIRST_CHUNK_CHARS = 6_000;
const STREAM_CHUNK_CHARS = 18_000;
const FRAME_BUDGET_MS = 10;

function scheduleSoon(fn) {
  if (typeof queueMicrotask === 'function') {
    queueMicrotask(fn);
  } else if (typeof setTimeout !== 'undefined') {
    setTimeout(fn, 0);
  } else {
    fn();
  }
}

function scheduleNextFrame(fn) {
  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function') {
    window.requestAnimationFrame(fn);
  } else if (typeof setTimeout !== 'undefined') {
    setTimeout(fn, 0);
  } else {
    fn();
  }
}

function scheduleAfterPaint(fn) {
  if (typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function' && typeof setTimeout !== 'undefined') {
    window.requestAnimationFrame(() => setTimeout(fn, 0));
  } else {
    scheduleNextFrame(fn);
  }
}

function nowMs() {
  return (typeof performance !== 'undefined' && typeof performance.now === 'function')
    ? performance.now()
    : Date.now();
}

export function createReaderRenderer(context, { ui, tts }) {
  const { els, runtime } = context;

  function renderTextAsync(text, onComplete, options = {}) {
    if (!els.readerContent) return;
    const renderId = ++runtime.reader.activeRenderId;
    runtime.reader.flushRender = null;
    if (tts && typeof tts.invalidateTokenization === 'function') {
      tts.invalidateTokenization();
    }

    let loaderVisible = false;
    const showLoaderIfAllowed = () => {
      if (options.suppressLoader || loaderVisible) return;
      loaderVisible = true;
      ui.showLoader('Preparing reader...');
    };
    const hideLoaderIfShown = () => {
      if (!loaderVisible) return;
      loaderVisible = false;
      ui.hideLoader();
    };

    els.readerContent.textContent = '';
    const sourceText = typeof text === 'string' ? text : '';

    const startRender = () => {
      if (renderId !== runtime.reader.activeRenderId) return;
      let stream;
      try {
        stream = createChunkedMarkdownStream(sourceText, true);
      } catch (err) {
        if (renderId !== runtime.reader.activeRenderId) return;
        hideLoaderIfShown();
        ui.showStatus(`Could not render this text safely: ${formatError(err)}`, 'error');
        return;
      }

      const flushRemaining = () => {
        if (renderId !== runtime.reader.activeRenderId || stream.done) {
          if (runtime.reader.flushRender === flushRemaining) {
            runtime.reader.flushRender = null;
          }
          return;
        }
        try {
          let batch = '';
          while (!stream.done) {
            const chunkHtml = stream.nextChunk(STREAM_CHUNK_CHARS);
            if (chunkHtml) batch += `<div class="reader-chunk">${chunkHtml}</div>`;
          }
          if (batch && renderId === runtime.reader.activeRenderId && els.readerContent) {
            els.readerContent.insertAdjacentHTML('beforeend', batch);
          }
        } catch (err) {
          if (renderId === runtime.reader.activeRenderId) {
            ui.showStatus(`Could not render this text safely: ${formatError(err)}`, 'error');
          }
        } finally {
          if (runtime.reader.flushRender === flushRemaining) {
            runtime.reader.flushRender = null;
          }
        }
      };

      const pumpRemaining = () => {
        if (renderId !== runtime.reader.activeRenderId) return;
        if (stream.done) {
          if (runtime.reader.flushRender === flushRemaining) {
            runtime.reader.flushRender = null;
          }
          return;
        }
        try {
          const deadline = nowMs() + FRAME_BUDGET_MS;
          let batch = '';
          let chunksInFrame = 0;
          while (!stream.done && (chunksInFrame === 0 || nowMs() < deadline)) {
            const chunkHtml = stream.nextChunk(STREAM_CHUNK_CHARS);
            if (chunkHtml) {
              batch += `<div class="reader-chunk">${chunkHtml}</div>`;
              chunksInFrame += 1;
            }
          }
          if (renderId !== runtime.reader.activeRenderId) return;
          if (batch && els.readerContent) {
            els.readerContent.insertAdjacentHTML('beforeend', batch);
          }
          if (!stream.done) {
            scheduleNextFrame(pumpRemaining);
          } else if (runtime.reader.flushRender === flushRemaining) {
            runtime.reader.flushRender = null;
          }
        } catch (err) {
          if (renderId !== runtime.reader.activeRenderId) return;
          if (runtime.reader.flushRender === flushRemaining) {
            runtime.reader.flushRender = null;
          }
          ui.showStatus(`Could not render this text safely: ${formatError(err)}`, 'error');
        }
      };

      try {
        if (stream.isFallback) {
          const runFallbackRender = () => {
            if (renderId !== runtime.reader.activeRenderId) return;
            try {
              const fullHtml = stream.nextChunk(sourceText.length);
              if (renderId !== runtime.reader.activeRenderId) return;
              if (fullHtml && els.readerContent) {
                els.readerContent.insertAdjacentHTML('beforeend', fullHtml);
              }
              hideLoaderIfShown();
              if (onComplete && renderId === runtime.reader.activeRenderId) onComplete();
            } catch (err) {
              if (renderId !== runtime.reader.activeRenderId) return;
              hideLoaderIfShown();
              ui.showStatus(`Could not render this text safely: ${formatError(err)}`, 'error');
            }
          };
          if (sourceText.length > STREAM_THRESHOLD) {
            showLoaderIfAllowed();
            scheduleAfterPaint(runFallbackRender);
          } else {
            runFallbackRender();
          }
          return;
        }

        if (sourceText.length <= STREAM_THRESHOLD) {
          let html = '';
          if (sourceText.length > CHUNK_WRAP_THRESHOLD) {
            const firstPart = stream.nextChunk(FIRST_CHUNK_CHARS);
            if (firstPart) html += `<div class="reader-chunk">${firstPart}</div>`;
            while (!stream.done) {
              const part = stream.nextChunk(STREAM_CHUNK_CHARS);
              if (part) html += `<div class="reader-chunk">${part}</div>`;
            }
          } else {
            html = stream.nextChunk(sourceText.length + 1);
          }
          if (renderId !== runtime.reader.activeRenderId) return;
          if (html && els.readerContent) {
            els.readerContent.insertAdjacentHTML('beforeend', html);
          }
          hideLoaderIfShown();
          if (onComplete && renderId === runtime.reader.activeRenderId) onComplete();
          return;
        }

        const firstChunk = stream.nextChunk(FIRST_CHUNK_CHARS);
        if (renderId !== runtime.reader.activeRenderId) return;
        if (firstChunk && els.readerContent) {
          els.readerContent.insertAdjacentHTML('beforeend', `<div class="reader-chunk">${firstChunk}</div>`);
        }
        hideLoaderIfShown();
        if (!stream.done) {
          runtime.reader.flushRender = flushRemaining;
        }
        if (onComplete && renderId === runtime.reader.activeRenderId) onComplete();
        if (!stream.done && renderId === runtime.reader.activeRenderId) {
          scheduleAfterPaint(pumpRemaining);
        }
      } catch (err) {
        if (renderId !== runtime.reader.activeRenderId) return;
        runtime.reader.flushRender = null;
        hideLoaderIfShown();
        ui.showStatus(`Could not render this text safely: ${formatError(err)}`, 'error');
      }
    };

    scheduleSoon(startRender);
  }

  return { renderTextAsync };
}
