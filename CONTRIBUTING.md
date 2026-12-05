# Contributing to Reader Webapp

Thank you for contributing to Reader Webapp. This guide covers project scope boundaries, local Kotlin Multiplatform setup, maintenance checklists, and CI verification.

## Scope & Design Principles

- **In scope:** Pasted plain text and Markdown reading, defensive sanitization, visual/typography presets, keyboard/swipe navigation, accessibility, responsive layout, browser Web Speech API TTS, and offline app-shell caching.
- **Out of scope:** File uploads, in-reader text editing, bookmarks, exports, user accounts, backend services, external CDNs/fonts, or persisting user text/settings across reloads.
- Keep application, Service Worker, and test code in Kotlin (aside from the minimal Gradle webpack/Karma config snippets under `webpack.config.d/` and `karma.config.d/`), and preserve the strict CSP in `web-app/src/jsMain/resources/index.html`.

## Development Setup

1. Install **JDK 21** and **Node.js 22**, and enable Yarn via Corepack (Gradle reuses the system Node/Yarn rather than downloading them):

```bash
corepack enable
```

2. Build the production PWA bundle and run the full verification suite:

```bash
./gradlew assembleDist :web-app:jvmTest :web-app:jsBrowserTest :service-worker:jvmTest :service-worker:jsBrowserTest :e2e-tests:test
```

3. Preview the assembled bundle locally:

```bash
python3 -m http.server 8080 --directory build/dist/pwa
```

### Browser & E2E Runner Overrides

- **Karma (`jsBrowserTest`):** Automatically checks `CHROME_BIN`, `CHROME_EXECUTABLE`, and `/usr/bin/google-chrome`, running Chrome headless with `--no-sandbox`, `--disable-gpu`, and `--disable-dev-shm-usage`.
- **Playwright (`:e2e-tests:test`):** Always run `assembleDist` before `:e2e-tests:test` so `build/dist/pwa/` is up to date. Optional Gradle system properties and environment variables:
  - `-Dheadless=false` / `-DslowMo=100` — inspect tests visually.
  - `-DbrowserExe=/path/to/chromium` (or `BROWSER_EXE` / `PLAYWRIGHT_CHROMIUM_EXECUTABLE` / `CHROMIUM_EXECUTABLE` / `CHROME_EXECUTABLE`) — point Playwright at a local browser binary.
  - `PLAYWRIGHT_BROWSERS_PATH` — override browser cache location (auto-detects `/opt/ms-playwright` if present).
  - `-DdistDir=/path/to/pwa` — test an alternate distribution directory.
  - `-DincludeTags=...` / `-DexcludeTags=...` — filter JUnit 5 tags.

## Maintenance Checklists

- **App-shell assets:** Whenever any file assembled into `build/dist/pwa/` is added, renamed, or updated for release, keep `ServiceWorkerConfig.APP_SHELL` synchronized and bump `ServiceWorkerConfig.CACHE_NAME` in `service-worker/src/commonMain/kotlin/io/reader/sw/ServiceWorkerConfig.kt`. Update the required artifact list in `.github/workflows/quality-checks.yml` as well (`DistributionIntegrityTest` also verifies `APP_SHELL` entries against `web-app/src/jsMain/resources/`).
- **HTML IDs & controls:** Add any new element ID in `web-app/src/jsMain/resources/index.html` to `ReservedDomIds.ALL` (lowercase) in `web-app/src/commonMain/kotlin/io/reader/markdown/ReservedDomIds.kt`. Keep range input defaults aligned with `min`/`max`/`step` (both invariants are enforced by `DistributionIntegrityTest`).
- **Themes & CSS:** Keep all 20 themes synchronized between `AppConstants` (`web-app/src/commonMain/kotlin/io/reader/core/Constants.kt`) and `web-app/src/jsMain/resources/style.css`, maintaining WCAG AA (`>= 4.5:1`) contrast, matching `THEME_COLORS` hex values, and `:root` Claude defaults.
- **Zero persistence & CSP:** Never introduce `localStorage`, `sessionStorage`, IndexedDB, cookies, CDN URLs, or `eval`-based webpack devtools. These constraints are verified statically by `DistributionIntegrityTest` and `.github/workflows/quality-checks.yml`, and dynamically by `ReaderAppE2eTest`.
- **Dependencies:** Keep all Kotlin, JetBrains Markdown, JUnit 5, and Playwright versions pinned in `gradle/libs.versions.toml`.
