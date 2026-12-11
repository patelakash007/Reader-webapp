# Architecture Guide

Reader Webapp is a local-first static Progressive Web App written in **Kotlin Multiplatform**, compiled via Gradle into a strict-CSP browser bundle (`reader-webapp.js`) and a standalone web-worker service worker (`sw.js`), assembled with static HTML/CSS/manifest/icon assets into `build/dist/pwa/`.

## High-Level Module Graph

```mermaid
flowchart TD
    HTML["web-app/src/jsMain/resources/index.html"] --> Main["io.reader.app.Main"]
    Main --> App["io.reader.app.App"]
    App --> DOM["io.reader.dom.AppElements / BrowserAppContext"]
    App --> UI["io.reader.ui.UiController"]
    App --> Settings["io.reader.settings.SettingsController"]
    App --> Reader["io.reader.reader.ReaderController"]
    App --> TTS["io.reader.tts.BrowserTtsFacade"]
    App -.-> SW["service-worker (sw.js)"]

    Settings --> Carousel["io.reader.settings.PresetCarouselController"]
    Reader --> Renderer["io.reader.reader.ReaderRenderer"]
    Reader --> Nav["io.reader.reader.ReaderNavigation"]
    Renderer --> MD["io.reader.markdown.MarkdownParser"]
    MD --> Fast["FastMarkdownScanner"]
    MD --> JB["JetBrainsMarkdownFallback"]
    MD --> San["UrlSanitizer / HeadingSlugifier / ReservedDomIds"]
    TTS --> TTSCtrl["io.reader.tts.TtsController"]
    TTSCtrl --> TTSCore["io.reader.tts.TtsCore"]
    TTS --> Tok["io.reader.tts.DomTokenizer"]
    TTS --> Ext["io.reader.tts.WebSpeechSupport"]
```

## Gradle Multi-Module Layout

| Module | Targets | Responsibility |
| --- | --- | --- |
| `:web-app` (`commonMain`) | JVM + JS | Pure platform-independent domain logic: `io.reader.core` (`AppConstants`, 20 presets, `Models`, `CoreUtils`), `io.reader.markdown` (`FastMarkdownScanner`, `JetBrainsMarkdownFallback` via `org.jetbrains:markdown`, `UrlSanitizer`, `HeadingSlugifier`, 48 `ReservedDomIds`, `MarkdownParser`), and `io.reader.tts` (`TtsCore` chunking/voice resolution/binary search, `TtsBridges` interfaces, and `TtsController` playback state machine) |
| `:web-app` (`jsMain`) | JS (IR) | Browser adapters (`org.w3c.dom`, `kotlinx.browser`, and `WebSpeechExternals`) for DOM lookup/state (`DomElements`), status/focusability/live announcer (`UiController`), settings/carousel/gestures (`SettingsController`, `PresetCarouselController`), streaming rendering (`ReaderRenderer`), mobile sheet focus trap (`ReaderNavigation`), lazy DOM word tokenization (`DomTokenizer`), Web Speech bridge (`BrowserTtsAdapter`), and `Main`/`App.init()` composition root |
| `:service-worker` | JVM + JS (`webworker`) | Pure `ServiceWorkerConfig` + `ServiceWorkerLogic` tested on JVM/JS, plus `ServiceWorkerEntry` compiling to `sw.js` (skipping registration outside `ServiceWorkerGlobalScope`) with canonical-only same-origin `GET` navigation interception (passing non-canonical navigations straight through), redirected navigation response normalization, atomic cache-first navigation, dual-key `/` ↔ `/index.html` caching, clone-failure & single-settlement Promise resilience, explicit `RequestInit` construction, and build-time SHA-256 content-hashed `APP_SHELL` caching (`reader-webapp-shell-<hash>`) |
| `:e2e-tests` | JVM (JUnit 5 + Playwright) | Opaque-box Playwright E2E regression suite (zero imports from `:web-app` or `:service-worker`) with self-contained `TestFixtures` and an in-process JDK `HttpServer` (`LocalPwaServer`) serving `build/dist/pwa/` simultaneously at `/` and `/Reader-webapp/` with strict RFC 3986 decoding, path/symlink containment, `302` `/Reader-webapp` redirect, and `Cache-Control: no-store` |

## Build & Distribution Pipeline

- **Root assembly (`assembleDist`):** Defined in `build.gradle.kts`, syncing `:web-app:jsBrowserDistribution` (excluding `**/*.map` and `**/*.LICENSE.txt`) and `sw.js` from `:service-worker:jsBrowserDistribution` into `build/dist/pwa/` with `DuplicatesStrategy.FAIL`.
- **Tooling & repositories:** `settings.gradle.kts` and `build.gradle.kts` resolve dependencies from Google's Maven Central mirror and configure Kotlin/JS (`NodeJsEnvSpec` and `YarnRootEnvSpec`) with `download = false` to reuse preinstalled Node.js 22 and Yarn. `gradle.properties` enables parallel execution, build caching, and `kotlin.js.yarn=true`. `:e2e-tests` is included conditionally when `e2e-tests/build.gradle.kts` exists.
- **Startup guards:** `io.reader.app.Main` skips auto-boot when `window.__karma__` is present or `#app` is absent, allowing `jsTest` browser suites to mount isolated DOM fixtures without double-initializing the app. Likewise, `io.reader.sw.ServiceWorkerEntry` skips event binding when not running inside a `ServiceWorkerGlobalScope`.

## Streaming Markdown & Lazy TTS Architecture

- **Hybrid Markdown parsing:** Uses a two-tier strategy sharing the same heading ID allocator, `[Image: <alt>]` placeholder rendering, HTML escaping, and URL allowlist:
  - **Document-level fallback (`MarkdownParser`):** If reference-style link definitions appear outside fenced code blocks (including `\r\n`, lone `\r`, and compact `[id]:url` syntax), `MarkdownParser` delegates the full document to `JetBrainsMarkdownFallback` (`org.jetbrains:markdown` GFM flavour) with `usesFallback = true`.
  - **Block/inline-level fallback (`FastMarkdownScanner`):** All other inputs scan linearly (`O(n)`) through `FastMarkdownScanner` (using strict CommonMark-style inline HTML tag/comment/CDATA/PI matching, CommonMark Type 1–6 HTML block paragraph interruption, and cached `>` scanning with linear-time memoization so non-tag `<...>` text keeps inline Markdown formatting) while delegating individual complex constructs (indented code blocks, nested/complex blockquotes, loose/complex lists, raw HTML blocks, bare URL/email autolinks, and links with titles or nested links) to `JetBrainsMarkdownFallback` without leaving streaming mode. `JetBrainsMarkdownFallback.renderInline` prefixes an unused sentinel marker so leading list/blockquote syntax inside headings or tables never produces nested blocks, wraps escaped raw HTML and `[Image: <alt>]` placeholders in private-use no-link markers so embedded URLs are never linkified, and rejects empty-host / single-label bare URL candidates in both `GFM_AUTOLINK` and bare-URL linkification.
- **Chunked streaming render (`ReaderRenderer`):**
  - `usesFallback == true` (reference-style link definitions): rendered in a single pass via `JetBrainsMarkdownFallback`, displaying the `#loader` overlay for documents `> 30,000` chars.
  - `<= 10,000` chars: rendered in a single pass.
  - `10,001`–`30,000` chars: rendered synchronously wrapped in `.reader-chunk` containers so TTS can tokenize lazily.
  - `> 30,000` chars (up to `1,000,000`): paints the first `6,000`-char chunk immediately, exposes a `flushRender` callback (used by both lazy TTS and in-document `#anchor` clicks targeting not-yet-mounted headings), and streams remaining `18,000`-char chunks across `requestAnimationFrame` frames within a `10 ms` per-frame budget.
- **Lazy TTS tokenization & resilience (`DomTokenizer`, `TtsController`, `BrowserTtsAdapter`):**
  - `DomTokenizer.createLazyChunkIndexer` shares `TextRunTokenizerState` with full DOM tokenization and indexes `.reader-chunk` text slices on demand without mutating DOM spans or materializing full-document snapshots (`O(1)` per-chunk metadata and inline chunk text) until needed for highlighting or hover-ahead (`pointerover`) pre-tokenization (including pre-play hover while the Speech section is open).
  - Hovering ahead never skips intermediate chunks and avoids redundant `O(n)` snapshot copies on already-tokenized chunks. If TTS reaches the end of currently mounted chunks during streaming, it invokes `flushRender` to materialize remaining chunks.
  - `BrowserTtsDomBridge.highlightWord` measures viewport geometry before mutating `classList` to avoid forced synchronous layout thrashing, `findWordIndexAtPoint` checks `.closest(".tts-word")` on the target before falling back to `elementFromPoint`, and `BrowserSpeechEngineBridge` defensively coerces dynamic Web Speech `SpeechSynthesisVoice` / `onboundary` / `onerror` fields while retaining a strong reference to `activeUtterance` so Chromium/WebKit do not garbage-collect active utterances mid-speech and drop `onend`/`onboundary` callbacks.
  - `TtsCore.resolveVoiceIndex` normalizes BCP-47 locale tags (`_` → `-`) case-insensitively, and `TtsController` cancels voice polling immediately upon `onvoiceschanged`, isolates stale callbacks with a monotonic `speechGeneration` counter, uses a 10 s desktop keep-alive and mobile cancel-and-restart pause/resume strategy, restarts cleanly on `resumeTTS()` whenever `!speech.isSpeaking` or an utterance ended while paused, and schedules a 15 s `pagehide` cancel timeout.

## Security, CSP & Zero-Persistence Guarantees

- **Strict CSP:** `index.html` enforces `default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'none'`. Both webpack configs (`web-app/webpack.config.d/pwa.js` and `service-worker/webpack.config.d/webworker.js`) explicitly set `devtool = false` and strip `EvalDevToolModulePlugin` / `EvalSourceMapDevToolPlugin` so production bundles execute cleanly under `script-src 'self'` without `'unsafe-eval'` or `'wasm-unsafe-eval'`.
- **Markdown XSS & ReDoS Defense:** Raw HTML blocks and strictly matched inline HTML tags/comments/CDATA/PIs are escaped via `CoreUtils.escapeHtml`, images emit `[Image: <alt>]`, bare-URL linkification is suppressed inside escaped HTML and image placeholders, links decode HTML entities before validating against `UrlSanitizer.normalizeSafeLinkHref` (rejecting non-allowlisted schemes, protocol-relative `//`, control chars, and unpaired surrogates), angle-bracket autolinks require explicit allowlisted schemes (`isAllowedUrlScheme`), reject control/`<` characters, and render display text entities literally, nested `<a>` tags are prevented, heading IDs never collide with `ReservedDomIds.ALL` (47 static `index.html` IDs + dynamic `liveAnnouncer`), and linear-time delimiter/bracket/paren/HTML/quote guards prevent quadratic backtracking.
- **Zero Persistence:** No `localStorage`, `sessionStorage`, IndexedDB, or cookie APIs are used anywhere in the application (verified statically in `DistributionIntegrityTest` and dynamically in `ReaderAppE2eTest`).
- **Subpath Portability & Atomic SW Caching:** All static asset paths and Service Worker registrations (`./sw.js` with `updateViaCache: 'none'`) are `./`-relative, webpack sets `publicPath = 'auto'`, `ServiceWorkerLogic` intercepts only canonical same-origin `GET` navigations and `APP_SHELL` requests (passing non-canonical and non-GET navigations straight through), serves canonical navigations and `APP_SHELL` assets atomically cache-first using a build-time SHA-256 content-hashed `CACHE_NAME` without poisoning the cache on non-ok responses or failing on disturbed `cloneResponse()` / Cache Storage errors, and `ServiceWorkerEntry` normalizes redirected navigation responses plus guards `respondWith` / callbacks with single-settlement `try/catch`.

## Verification Layers

1. **JVM unit, regression, stress & integrity (`:web-app:jvmTest`, `:service-worker:jvmTest`):**
   - `UtilsTest`, `MarkdownParserTest` (hybrid scanner/fallback, GFM tables/task lists, bare & angle-bracket URL/email autolinks, inline HTML/autolink validation, HTML-block paragraph interruption, inline fallback block isolation, no linkification inside escaped HTML/images, empty-host bare URL rejection, compact & `\r`-delimited reference link definitions, XSS/ReDoS including linear-time `<...>` scanning, 5,000 duplicate headings benchmark), `TtsCoreAndControllerTest` (chunking, surrogate pairs, 150,000-word lookup benchmark, BCP-47 locale normalization, voice polling/`onvoiceschanged` cleanup/timeout, boundary vs. estimate timer, stale generation guards, desktop keep-alive, mobile pause/resume, paused-utterance drop/end restart recovery, visibility/pagehide recovery, lazy `flushRender`), and `ServiceWorkerLogicTest` (versioned content-hashed install/activate, atomic cache-first, dual-key navigation mirroring, cache-storage and disturbed-response clone-failure recovery, non-ok cache protection, non-canonical/non-GET navigation & cross-origin pass-through, subpath scope).
   - `DistributionIntegrityTest`: verifies required static resources, strict CSP, zero CDN references across resources and Kotlin main sources, exact 48 `ReservedDomIds.ALL` parity with `index.html` + `liveAnnouncer`, `AppConstants` presets/themes/fonts/speed-step invariants, `ServiceWorkerConfig.APP_SHELL` sync with `web-app/src/jsMain/resources/`, range input `min`/`max`/`step`/`value` alignment, WCAG AA (`>= 4.5:1`) contrast and CSS hygiene across all 20 themes, and zero persistence APIs.
2. **Kotlin/JS headless Chrome Karma tests (`:web-app:jsBrowserTest`, `:service-worker:jsBrowserTest`):**
   - Runs all shared `commonTest` suites inside real headless Chromium **plus** browser-specific DOM suites in `web-app/src/jsTest/`: `DomTokenizerTest` (word wrapping, `<script>`/`<style>` exclusion, re-tokenization idempotency, bare-text block separation, lazy chunk indexer parity with full DOM tokenization) and `UiControllerTest` (single status banner routing across views, focusability save/restore, loader, and `#liveAnnouncer` reuse).
3. **Opaque-box Playwright E2E suite (`:e2e-tests:test`):**
   - Exercises the assembled `build/dist/pwa/` bundle end-to-end across desktop (`1365x900`) and mobile (`390x844`) viewports, mocked Web Speech API modes (`NORMAL`, `NO_BOUNDARY`, `SYNC_ERROR`, `UNSUPPORTED`), click-to-speak & link isolation, mid-playback voice switching, dynamic `voiceschanged`, async `synthesis-failed` recovery, global preset shortcuts & form-control isolation, mobile bottom sheet focus trap & dismissal paths, and real offline Service Worker reloads, cache-miss refills, and non-canonical 404 responses at both `/` and `/Reader-webapp/`.
4. **CI Gate & Deployment (`.github/workflows/quality-checks.yml`, `.github/workflows/deploy-pages.yml`):**
   - `quality-checks.yml` runs static CSP & no-CDN checks across `commonMain` and `jsMain` sources, builds `assembleDist`, verifies all 9 required files in `build/dist/pwa/`, and runs all JVM, Karma JS browser, and Playwright E2E suites on `ubuntu-24.04`.
   - `deploy-pages.yml` triggers via `workflow_run` after `Quality checks` succeeds on `main` pushes (or via `workflow_dispatch`), uses `cancel-in-progress: false`, checks out the verified commit SHA, skips superseded commits when `main` has moved ahead, runs `assembleDist`, and publishes `build/dist/pwa/` to GitHub Pages.
