# Architecture Guide

Reader Webapp is a local-first static Progressive Web App written in **Kotlin Multiplatform**, compiled via Gradle into a strict-CSP browser bundle (`reader-webapp.js`) and a standalone web-worker service worker (`sw.js`), assembled with static HTML/CSS/manifest/icon assets into `build/dist/pwa/`.

## High-Level Module Graph

```mermaid
flowchart TD
    HTML[web-app/src/jsMain/resources/index.html] --> Main[io.reader.app.Main]
    Main --> App[io.reader.app.App]
    App --> DOM[io.reader.dom.AppElements]
    App --> UI[io.reader.ui.UiController]
    App --> Settings[io.reader.settings.SettingsController]
    App --> Reader[io.reader.reader.ReaderController]
    App --> TTS[io.reader.tts.BrowserTtsFacade]
    App -.-> SW[service-worker -> sw.js]

    Settings --> Carousel[io.reader.settings.PresetCarouselController]
    Reader --> Renderer[io.reader.reader.ReaderRenderer]
    Reader --> Nav[io.reader.reader.ReaderNavigation]
    Renderer --> MD[io.reader.markdown.MarkdownParser]
    MD --> Fast[FastMarkdownScanner]
    MD --> JB[JetBrainsMarkdownFallback]
    TTS --> TTSCtrl[io.reader.tts.TtsController]
    TTSCtrl --> TTSCore[io.reader.tts.TtsCore]
    TTS --> Tok[io.reader.tts.DomTokenizer]
```

## Gradle Multi-Module Layout

| Module | Targets | Responsibility |
| --- | --- | --- |
| `:web-app` (`commonMain`) | JVM + JS | Pure platform-independent domain logic: `io.reader.core` (constants, 20 presets, models, utilities), `io.reader.markdown` (hybrid linear-time scanner + `org.jetbrains:markdown` GFM fallback, XSS URL allowlist, heading ID allocator, 48 reserved DOM IDs), and `io.reader.tts` (`TtsCore` chunking/voice resolution/binary search + `TtsController` playback state machine) |
| `:web-app` (`jsMain`) | JS (IR) | Thin browser adapters (`org.w3c.dom` + `kotlinx.browser` + Web Speech `external` interfaces) for UI status/focusability, settings/carousel/gestures, streaming renderer, mobile sheet navigation, DOM word tokenizer, and `App.init()` composition root |
| `:service-worker` | JVM + JS (`webworker`) | Pure `ServiceWorkerLogic` tested on JVM/JS + `ServiceWorkerEntry` compiling to `sw.js` with atomic cache-first navigation & `APP_SHELL` caching (`reader-webapp-shell-v22`) |
| `:e2e-tests` | JVM (JUnit 5 + Playwright) | Opaque-box Playwright E2E regression suite with an in-process JDK `HttpServer` serving `build/dist/pwa/` simultaneously at `/` and `/Reader-webapp/` |

## Security, CSP & Zero-Persistence Guarantees

- **Strict CSP:** `index.html` enforces `default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'none'`. Both webpack configs explicitly set `devtool = false` and strip eval devtool plugins so the production bundles execute cleanly under `script-src 'self'` without `'unsafe-eval'` or `'wasm-unsafe-eval'`.
- **Markdown XSS & ReDoS Defense:** Raw HTML blocks/tags are escaped via `CoreUtils.escapeHtml`, images emit `[Image: <alt>]`, links decode HTML entities before validating against `UrlSanitizer.normalizeSafeLinkHref`, heading IDs never collide with `ReservedDomIds.ALL`, and linear-time delimiter/bracket/paren guards prevent quadratic backtracking.
- **Zero Persistence:** No `localStorage`, `sessionStorage`, IndexedDB, or cookie APIs are used anywhere in the application (verified statically in `DistributionIntegrityTest` and dynamically in `ReaderAppE2eTest`).
- **Subpath Portability:** All static asset paths and Service Worker registrations are `./`-relative and webpack sets `publicPath = 'auto'`, ensuring identical behavior at `/` and `/Reader-webapp/`.

## Verification Layers

1. **JVM unit, regression, stress & integrity (`:web-app:jvmTest`, `:service-worker:jvmTest`):** Core utilities, hybrid Markdown/GFM/XSS/ReDoS tests, 5,000-heading & 150,000-word lookup benchmarks, TTS state machine tests, Service Worker logic tests, and `DistributionIntegrityTest` (CSP, no CDNs, 48 reserved DOM IDs, range input alignment, WCAG AA `>= 4.5:1` contrast across all 20 themes, zero persistence APIs).
2. **Kotlin/JS headless Chrome Karma tests (`:web-app:jsBrowserTest`, `:service-worker:jsBrowserTest`):** Runs the shared `commonTest` suites inside real Chromium.
3. **Opaque-box Playwright E2E suite (`:e2e-tests:test`):** Tests the assembled `build/dist/pwa/` bundle end-to-end across desktop (`1365x900`) and mobile (`390x844`) viewports, mocked Web Speech API modes (`NORMAL`, `SYNC_ERROR`, `UNSUPPORTED`), and real offline Service Worker reloads at both `/` and `/Reader-webapp/`.
