# Contributing to Reader Webapp

Thank you for contributing to Reader Webapp. This guide covers project scope boundaries, local Kotlin Multiplatform setup, maintenance checklists, and CI verification.

## Scope & Design Principles

- **In scope:** Pasted plain text and Markdown reading, defensive sanitization, visual/typography presets, accessibility, responsive layout, browser Web Speech API TTS, and offline app-shell caching.
- **Out of scope:** File uploads, in-reader text editing, bookmarks, exports, user accounts, backend services, external CDNs/fonts, or persisting user text/settings across reloads.
- Keep all executable application, Service Worker, build, and test code in Kotlin, and preserve the strict CSP in `web-app/src/jsMain/resources/index.html`.

## Development Setup

1. Install **JDK 21** and **Node.js 22** (with Yarn via Corepack).
2. Build the production PWA bundle and run all checks:

```bash
./gradlew assembleDist :web-app:jvmTest :web-app:jsBrowserTest :service-worker:jvmTest :service-worker:jsBrowserTest :e2e-tests:test
```

3. Preview locally:

```bash
python3 -m http.server 8080 --directory build/dist/pwa
```

## Maintenance Checklists

- **App-shell assets:** Whenever any file assembled into `build/dist/pwa/` is added, renamed, or updated for release, keep `ServiceWorkerConfig.APP_SHELL` synchronized and bump `ServiceWorkerConfig.CACHE_NAME` in `service-worker/src/commonMain/kotlin/io/reader/sw/ServiceWorkerConfig.kt`.
- **HTML IDs & controls:** Add any new element ID in `web-app/src/jsMain/resources/index.html` to `ReservedDomIds.ALL` (lowercase) in `web-app/src/commonMain/kotlin/io/reader/markdown/ReservedDomIds.kt`. Keep range defaults aligned with `min`/`step` (verified by `DistributionIntegrityTest`).
- **Themes & CSS:** Keep all 20 themes synchronized between `AppConstants` and `web-app/src/jsMain/resources/style.css`, maintaining WCAG AA (`>= 4.5:1`) contrast and `:root` Claude defaults.
- **Zero persistence & CSP:** Never introduce `localStorage`, `sessionStorage`, IndexedDB, cookies, CDN URLs, or `eval`-based webpack devtools.
