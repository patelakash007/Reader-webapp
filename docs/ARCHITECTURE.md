# Architecture Guide

Reader Webapp is a zero-build, zero-backend static web application composed of browser-native ES modules (`src/*.mjs`), a single stylesheet (`style.css`), a strict-CSP HTML shell (`index.html`), a vendored Markdown parser (`vendor/marked.esm.mjs`), and an offline app-shell service worker (`sw.js`).

## High-Level Module Graph

```mermaid
flowchart TD
    HTML[index.html] --> Shim[script.js]
    Shim --> App[src/app.mjs]
    App --> DOM[src/dom.mjs]
    App --> Context[src/context.mjs]
    App --> UI[src/ui.mjs]
    App --> Settings[src/settings.mjs]
    App --> Reader[src/reader.mjs]
    App --> TTSCtrl[src/tts-controller.mjs]
    App -.-> SW[sw.js]

    Reader --> MD[src/markdown-parser.mjs]
    MD --> Marked[vendor/marked.esm.mjs]
    Settings --> Carousel[src/preset-carousel.mjs]
    Reader --> Renderer[src/reader-renderer.mjs]
    Reader --> Nav[src/reader-navigation.mjs]
    Renderer --> MD
    TTSCtrl --> TTSCore[src/tts-core.mjs]
```

*Cross-cutting leaf modules `src/constants.mjs` and `src/utils.mjs` are imported across the graph and omitted from the diagram for clarity.*

## Bootstrap & Shared Context

1. **`index.html`** loads `style.css` and defers `script.js`.
2. **`script.js`** acts as a lightweight compatibility entry point that dynamically imports `./src/app.mjs` and invokes `init()`, displaying an error banner in `#statusMessage` if initialization fails.
3. **`src/app.mjs`** guards initialization per document via a `WeakSet` (`initializedDocuments`) so a document is never initialized twice while unit tests can safely initialize distinct mock documents. It:
   - Collects DOM references via `collectElements()` (`src/dom.mjs`).
   - Builds the shared state/runtime container via `createAppContext()` (`src/context.mjs`).
   - Instantiates `ui`, `tts`, `settings` (wired with `onSettingsSectionToggle` → `reader.syncMobileSheetHeight()`), and `reader` with explicit dependency injection (avoiding global singletons).
   - Registers `./sw.js` with `{ updateViaCache: 'none' }` (immediately if `document.readyState === 'complete'`, otherwise on `window` `load`).
   - Binds events, disables initial focusability on `#toolbar` and `#audioPlayerBar`, applies clean default values (`light` mode, preset `0` `Claude`, size `medium`, line height `1.85`, letter spacing `-0.015em`, margins `24px`, voice rate `1.0x`) along with their live UI readouts, and initializes Web Speech voices (`tts.initializeVoices()`).

### State Structure (`src/context.mjs`)

`createAppContext(els, doc)` separates state into two buckets:
- **`context.state`**: UI/interaction state (current text, active preset/mode, timers, carousel drag and swipe gesture tracking).
- **`context.runtime`**: Operational state split into `runtime.reader` (`activeRenderId`, `lastActiveElement`, `flushRender`) and `runtime.tts` (voices, word spans/metadata, `chunkEntries`, `activeSpan`, chunk queue, playback state machine, timers, monotonic `speechGeneration`, mobile/support flags).

## Module Reference (`src/`)

| Module | Responsibility |
| --- | --- |
| `app.mjs` | Composition root, default initialization, and service worker registration |
| `constants.mjs` | Character limit (`1,000,000`), valid fonts/sizes/themes, `THEME_COLORS`, 20 presets (`lightPresets`, `darkPresets`), and TTS timing/chunk/speed constants |
| `context.mjs` | Shared per-document `state` and `runtime` container |
| `dom.mjs` | Centralized DOM lookup (`collectElements`) |
| `markdown-parser.mjs` | Linear-time (`O(n)`) block/inline Markdown scanner (`createChunkedMarkdownStream`) with vendored `Marked` fallback, ReDoS/quadratic delimiter guards, URL allowlisting, HTML escaping, heading ID slugification & deduplication, reserved ID protection, smart heading heuristics, and `enforceExtractedTextLimit()` |
| `preset-carousel.mjs` | Preset track animation, on-demand rAF drag physics, touch/mobile swipe gestures with two-finger pinch cancellation, gesture hint toast (`<Mode> · <desc>`), and keyboard shortcut eligibility |
| `reader-navigation.mjs` | Mobile bottom sheet dialog semantics (`role="dialog"`, `aria-modal="true"`), `--mobile-sheet-height` CSS variable sync, focus trap (including the `position: fixed` `#mobileFab` Close pill), scroll lock, and viewport resize synchronization |
| `reader-renderer.mjs` | Streaming, frame-budgeted Markdown rendering into `.reader-chunk` (`content-visibility: auto`) containers with render-ID cancellation and paint-scheduled fallback loader |
| `reader.mjs` | View switching (`enterReader`/`goBack`), scroll progress bar, desktop/tablet toolbar auto-hide/hover lock and tap-reveal guards, click-to-speak gating, and global keyboard handling |
| `settings.mjs` | Font, theme, `theme-color` meta sync, size, live typography readouts (`line-height`, `letter-spacing`, responsive margin cap), exclusive accordion toggling, and `.tts-interactive` class sync |
| `tts-core.mjs` | 190-character boundary chunking, voice deduplication/sorting/selection, linear-time DOM text collector, and incremental lazy `.reader-chunk` indexer/tokenizer |
| `tts-controller.mjs` | Web Speech API playback state machine, synchronous `speak()` exception recovery, inline SVG play/pause icons, word highlighting, fallback estimation timer, desktop keep-alive, and page visibility/hide recovery |
| `ui.mjs` | Single-active-banner status routing (`#statusMessage` / `#readerStatusMessage`), loading overlay, debounced polite `aria-live` announcer (`#liveAnnouncer`), and `inert`/`tabindex` focusability management |
| `utils.mjs` | `escapeHtml`, `formatError`, numeric/index clamping, `getElementTarget`, `getScrollTop`, capability-based `isMobileDevice`, `getDoc`, `isListenSectionOpen`, and `cancelPendingRender` |

## Markdown Parsing & Security Pipeline

All pasted input flows through `enforceExtractedTextLimit()` (enforcing `MAX_EXTRACTED_TEXT_CHARS = 1_000_000`) and then `createChunkedMarkdownStream()` (or `createMarkdownRenderer()`) in `src/markdown-parser.mjs`:

- **Parser engine:** Uses a custom linear-time (`O(n)`) block and inline scanner (`createFastBlockScanner` / `parseInlineFast`) for standard CommonMark/GFM constructs, delegating reference-style link documents (detected outside fenced code blocks via `hasReferenceLinkDefs()`) and complex nested blocks (loose/indented lists, complex blockquotes, raw HTML blocks, bare autolinks, and titled/nested links) to vendored `marked` v15.0.12 (`vendor/marked.esm.mjs`, configured with `gfm: true`, `breaks: false`).
- **HTML neutralization:** Both the fast-path parser and `marked`'s custom `html` renderer escape raw HTML with `escapeHtml()`, preventing script injection or arbitrary markup.
- **Link allowlist (`normalizeSafeLinkHref`):** Decodes HTML entities, trims whitespace, rejects ASCII control characters (`<= 0x1F`, `0x7F`), rejects protocol-relative URLs (`//...`), and only permits `http:`, `https:`, `ftp:`, `mailto:`, single-slash root-relative paths (`/...`), and fragment anchors (`#...`). Unsafe links render as plain anchor text; non-fragment links receive `target="_blank" rel="noopener noreferrer"`.
- **Image handling:** Markdown images render as `[Image: <escaped alt>]` so no external image requests occur.
- **Tables & task lists:** Tables are wrapped in `<div class="table-wrap">` for horizontal scrolling, with explicit CSS rules for `th[align="center"]`, `td[align="center"]`, `th[align="right"]`, and `td[align="right"]` preserving GFM column alignment; GFM task list items render disabled checkboxes.
- **Linear-time ReDoS & quadratic guards:** `parseInlineFast` uses a doubly-linked CommonMark delimiter list (`dPrev`/`dNext` `Int32Array`s) with opener bottoms plus lazy linear-time match/failure guards for unclosed/nested `*`, `_`, `~`, `` ` ``, `<`, `[`, and `(` sequences (skipping inline code spans during strikethrough scanning and preserving titled/padded links). The `marked` fallback's `tokenizer.emStrong` hook builds `Int32Array` prefix-balance and suffix-closing-count tables (`buildEmStrongIndex`, queried via binary search in `findFirstEventAtOrAfter`) for masked sources `>= 64` characters, and clears the per-pass cache in a `finally` block on every `marked` invocation.
- **Heading IDs & Smart Headings:**
  - Single-line standalone all-caps paragraphs (4–55 chars) are promoted to `<h2>` unless excluded by false-positive guards (e.g., `NOTE`, `WARNING`, `CAUTION`, `PLEASE`, `DO NOT`, `NOTICE`, or short acronym joins like `CPU AND GPU`).
  - Headings receive Unicode-aware slugified IDs deduplicated in `O(1)` per document (`-1`, `-2`, … via per-slug counters) and checked against `RESERVED_DOM_IDS` so user content can never collide with app-shell element IDs.
- **CSP defense-in-depth:** `index.html` declares `default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'none'`.

## Incremental Rendering & Concurrency

`src/reader-renderer.mjs` prevents UI freezes on large documents:

- Each `renderTextAsync()` call increments `runtime.reader.activeRenderId`, clears `runtime.reader.flushRender`, invalidates any previous TTS tokenization, and defers rendering via `queueMicrotask` (falling back to `setTimeout(..., 0)`).
- **Short & medium pastes (`<= 30,000` chars):** Rendered in a single pass; pastes over `CHUNK_WRAP_THRESHOLD = 10,000` characters are wrapped in `<div class="reader-chunk">` containers (`content-visibility: auto; contain-intrinsic-block-size: auto 1800px`) for layout containment and lazy TTS indexing.
- **Large pastes (`> 30,000` chars):** Paints the first `FIRST_CHUNK_CHARS = 6,000`-character chunk immediately, calls `onComplete` (`enterReader`), and streams remaining `STREAM_CHUNK_CHARS = 18,000`-character chunks across animation frames using a **10 ms** frame budget (`FRAME_BUDGET_MS = 10`). Exposes `runtime.reader.flushRender` so TTS can synchronously flush remaining chunks if playback or a click-to-speak jump reaches the end.
- **Reference-link fallback:** When `stream.isFallback` is true and input exceeds `STREAM_THRESHOLD`, displays the loading overlay and schedules the synchronous full-document `marked` parse after paint (`scheduleAfterPaint`) so the spinner actually renders before parsing.
- Every async step checks `renderId === runtime.reader.activeRenderId`. Calling `goBack()`, `clearText()`, or starting another render increments `activeRenderId`, immediately aborting in-flight work so stale DOM or callbacks cannot leak.

## Responsive Layout, Theming & Accessibility

- **20 Themes (`style.css` + `src/constants.mjs`):** `:root` defaults match the `Claude` preset (eliminating cold-load flash before JS executes). All 10 light and 10 dark presets define CSS custom properties (`--bg`, `--card`, `--text`, `--text2`, `--accent`, `--on-accent`, `--ui-positive`, `--ui-negative`, `--toolbar-bg`) with `color-mix()` tinting and a subtle SVG paper-grain overlay on `body::before` behind `#app` (`z-index: 0`). The floating audio player speed chip (`.audio-bar-chip`) uses `var(--text)` on `var(--bg)` (and `var(--on-accent)` on `var(--accent)` on hover) to preserve contrast across all 20 themes. Contrast is verified in `tests/test_regressions.js` for WCAG AA (`>= 4.5:1`). Applying a preset also updates `<meta name="theme-color">`.
- **Responsive breakpoints (`style.css`):**
  - **Desktop (`> 960px`):** 3-column floating settings cards (`.settings-drawer` grid `minmax(250px, 1.2fr) minmax(250px, 1.25fr) minmax(220px, 1fr)`, sized to fit viewports starting at `961px` without horizontal overflow) inside an auto-hiding fixed top shelf (exclusive accordion, 3.5 s idle timer paused on pointer hover or keyboard focus, revealed on top-edge mouse move `<= 80px`, guarded click/tap, or `Tab`). Tap-reveal ignores active text selections, `#` anchor links, `touchstart` scrolling, and active click-to-speak regions.
  - **Tablet (`641px–960px`):** 2-column dense settings grid with full-width active section and exclusive accordion.
  - **Mobile (`<= 640px`):** Floating action button (`#mobileFab`) toggles `#toolbar` as a modal bottom sheet (`role="dialog"`, `aria-modal="true"`) with scroll lock (`body.mobile-sheet-active`), backdrop/handle dismissal, dynamic `--mobile-sheet-height` syncing so the Close pill anchors cleanly above the sheet across accordion toggles and resizes, focus restoration (`runtime.reader.lastActiveElement`), and a keyboard `Tab`/`Shift+Tab` focus trap. Inside `src/reader-navigation.mjs`, `isElementVisible()` checks `[hidden]` ancestors and `getComputedStyle()` (handling `position: fixed` elements whose `offsetParent` is `null` via `getBoundingClientRect()`), so the focus trap explicitly cycles across all visible `#toolbar` controls and the floating Close pill (`#mobileFab`). On touch devices, `attachGestureArea()` in `src/preset-carousel.mjs` cancels active single-finger swipe tracking whenever a second finger touches (`touches.length !== 1`) so pinch-to-zoom never triggers a preset change.
- **Focusability, Status & Reduced Motion:** `ui.setContainerFocusable()` toggles both `inert` and saved `tabindex` values (and toggles `aria-hidden` on `#toolbar`), while `#audioPlayerBar` updates its own `aria-hidden` state via `app.mjs` and `tts-controller.mjs`. `ui.showStatus()` updates only the active view's status banner (`#readerStatusMessage` in reader mode, `#statusMessage` otherwise) and clears the inactive banner to prevent duplicate `aria-live` announcements. `@media (prefers-reduced-motion: reduce)` disables CSS transitions/animations, and TTS auto-scroll switches from `smooth` to `auto` when reduced motion is enabled or narration speed exceeds `1.5x`.

## Text-to-Speech (TTS) Engine

The TTS subsystem is split into pure helpers (`src/tts-core.mjs`) and the stateful controller (`src/tts-controller.mjs`):

- **Lazy DOM Tokenization (`tokenizeReaderDOM` & `createLazyChunkIndexer`):** Runs only when narration starts or click-to-speak is triggered (never on initial document render). A single-pass linear `collectTextRuns()` collector wraps words in `<span class="tts-word" data-word-idx="N">` while preserving nested inline markup, `<br>` boundaries, inter-word/trailing whitespace, and block separations (`\n\n`). On multi-chunk (`.reader-chunk`) documents, `createLazyChunkIndexer()` indexes and wraps only the active or hovered chunk(s) on demand while `tts-controller.mjs` tracks `queuedChunkCount` so hovering ahead never skips unqueued chunks. Re-running full tokenization unwraps existing `.tts-word` spans first so it is idempotent.
- **Click-to-Speak:** Gated by `isClickToSpeakEnabled()` (active only when TTS is playing/paused or the Speech settings section is expanded) and ignores active text selections, links, and buttons.
- **Chunking (`chunkText`):** Splits spoken text into chunks targeting `CHUNK_TARGET = 190` characters (avoiding browser utterance length/15-second drop limits), preferring sentence boundaries (`[.!?]`), then clause boundaries (`[,;:]`), then whitespace, and adjusting split points to avoid bisecting UTF-16 surrogate pairs.
- **Playback Concurrency & Error Recovery:** Every start/restart/stop/mobile-pause increments `session.speechGeneration`; utterance callbacks (`onstart`, `onboundary`, `onend`, `onerror`) ignore stale generations. `speakChunk()` wraps utterance construction and `synth.speak()` in a `try / catch` block (handling synchronous exceptions such as `NotAllowedError` alongside asynchronous `utterance.onerror` events), surfacing an error status banner, resetting state and active word highlights via `stopTTS()`, and returning a boolean so `startSpeech()` and `resumeSpeech()` only announce active narration when `speak()` succeeds.
- **Highlighting & Fallback:** Uses `utterance.onboundary` (`charIndex`) when supported, with an O(1) current/next-word fast path and binary search (`findWordIndexByChar`) for jumps. If a browser does not emit boundary events, a fallback timer (`BOUNDARY_FALLBACK_MS = 100`, `WORDS_PER_MIN = 180`) estimates progression.
- **Cross-Browser Resilience:**
  - Voice loading listens to `onvoiceschanged` and polls every `250ms` up to `5000ms`, deduplicating and sorting voices and matching the user's locale.
  - On desktop, a `10000ms` keep-alive calls `synth.pause(); synth.resume()` to work around Chromium speech stalls.
  - On touch-primary mobile devices (`isMobileDevice()`), pausing cancels the utterance and resuming restarts cleanly from `currentWordIndex`.
  - `visibilitychange` (when hidden) pauses active playback and flags `visibilityInterrupted` so resuming restarts cleanly from `currentWordIndex`. `pagehide` also pauses playback and starts a `15000ms` (`PAGEHIDE_CANCEL_TIMEOUT`) timer—cleared on `pageshow`, resume, or stop—that cancels pending speech and sets `speechCanceledWhileHidden`. On desktop, any pause lasting longer than `10000ms` likewise restarts cleanly from `currentWordIndex` on resume.

## Service Worker (`sw.js`)

- **Atomic precaching (`install`):** Precaches all 24 `APP_SHELL` URLs into `CACHE_NAME` (`reader-webapp-shell-v20`) with `{ cache: 'reload' }` and calls `self.skipWaiting()`.
- **Cache cleanup (`activate`):** Deletes stale caches matching `reader-webapp-*` and calls `self.clients.claim()`.
- **Fetch strategies:**
  - **Canonical navigations (`./`, `./index.html`):** Atomic cache-first from `CACHE_NAME` (keeping HTML synchronized with cached CSS/JS modules across updates without mutating the active cache in place), fetching with `{ cache: 'no-cache', credentials: 'same-origin' }` and mirroring under both `ROOT_URL` and `INDEX_URL` only on cache misses.
  - **Canonical app-shell assets:** Atomic cache-first (`cacheFirstAppShell`) — serves precached assets immediately from `CACHE_NAME` without mutating the active cache in place (preventing cross-module ES version skew), fetching with `cache: 'no-cache'` and populating the cache only on cache misses.
  - **Everything else:** Passes through to the network untouched.

## Verification Layers

Automated checks in `.github/workflows/quality-checks.yml` span four layers:

1. **Static hygiene & lint:** Required-file, CSP, and no-CDN checks, ESM syntax/import/export validation (`scripts/check-syntax.js`), and pinned ESLint (`8.57.1`).
2. **PWA & service worker integrity:** Manifest, icon, and `APP_SHELL` module-graph completeness (`scripts/validate-pwa.js`) plus simulated SW install/activate/fetch tests (`tests/test_pwa.js`).
3. **Node unit, regression & stress suites:** Lightweight DOM-mocked (`tests/mock_dom.js`) unit, TTS controller, CSS/WCAG contrast/UI regression (`tests/test_regressions.js`), and large-document + pathological emphasis (`O(n)` ReDoS guard) stress (`tests/test_empirical_stress.js`) tests.
4. **Headless browser E2E checks:** Deep desktop and mobile Playwright regression suite (`scripts/deep-playwright.js`) running against an in-process static server (`scripts/browser-smoke-utils.js`), verifying ES module requests, sanitization, GFM table column alignment, carousel drag, typography, TTS lifecycle, offline SW reload, mobile bottom sheet flow (including `Tab` / `Shift+Tab` focus-trap traversal through `#mobileFab`), and FAB clearance.
