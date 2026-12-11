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

- **Karma (`jsBrowserTest`):** Automatically checks `CHROME_BIN`, `CHROME_EXECUTABLE`, and `/usr/bin/google-chrome`, running Chrome headless with `--no-sandbox` (plus `--disable-gpu` and `--disable-dev-shm-usage` via `web-app/karma.config.d/chrome.js` and `service-worker/karma.config.d/chrome.js`).
- **Playwright (`:e2e-tests:test`):** Always run `assembleDist` before `:e2e-tests:test` so `build/dist/pwa/` is up to date. Browser resolution follows this order:
  1. **Explicit override:** `-DbrowserExe=/path/to/chromium` or `BROWSER_EXE` / `PLAYWRIGHT_CHROMIUM_EXECUTABLE` / `CHROMIUM_EXECUTABLE`.
  2. **Playwright managed Chromium:** Uses `PLAYWRIGHT_BROWSERS_PATH` (auto-detects `/opt/ms-playwright` and automatically sets `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` when `/opt/ms-playwright`, an explicit browser override, or `/usr/bin/google-chrome` is present).
  3. **System fallback:** If managed Chromium is unavailable, falls back to `CHROME_EXECUTABLE` and standard Linux paths (`/usr/bin/google-chrome`, `/usr/bin/chromium`, etc.).
- **Additional E2E options:**
  - `-Dheadless=false` / `-DslowMo=100` — inspect tests visually.
  - `-DdistDir=/path/to/pwa` — test an alternate distribution directory (`LocalPwaServer` also supports `DIST_DIR` when invoked directly).
  - `-DincludeTags=...` / `-DexcludeTags=...` — filter JUnit 5 tags (tests are tagged `@Tag("e2e")`).

## Maintenance Checklists

- **App-shell assets:** Whenever any file assembled into `build/dist/pwa/` is added or renamed, keep `ServiceWorkerConfig.APP_SHELL` synchronized in `service-worker/src/commonMain/kotlin/io/reader/sw/ServiceWorkerConfig.kt` (its `CACHE_NAME` is automatically content-hashed from `web-app` sources and resources at build time via `generateSwCacheVersion`). Update the required artifact list in `.github/workflows/quality-checks.yml` (and `MANIFEST_ICONS` in `e2e-tests/src/test/kotlin/io/reader/e2e/harness/TestFixtures.kt` if icons change); `DistributionIntegrityTest` also verifies `APP_SHELL` entries against `web-app/src/jsMain/resources/`.
- **HTML IDs & controls:** Add any new element ID in `web-app/src/jsMain/resources/index.html` to `ReservedDomIds.ALL` (lowercase) in `web-app/src/commonMain/kotlin/io/reader/markdown/ReservedDomIds.kt` and `ALL_STATIC_DOM_IDS` in `e2e-tests/src/test/kotlin/io/reader/e2e/harness/TestFixtures.kt`. Keep range input defaults aligned with `min`/`max`/`step` and `RANGE_SPECS` (enforced by `DistributionIntegrityTest` and `ReaderAppE2eTest`).
- **Themes & CSS:** Keep all 20 themes synchronized across `AppConstants` (`web-app/src/commonMain/kotlin/io/reader/core/Constants.kt`), `web-app/src/jsMain/resources/style.css`, and `LIGHT_PRESETS`/`DARK_PRESETS` in `e2e-tests/src/test/kotlin/io/reader/e2e/harness/TestFixtures.kt`, maintaining WCAG AA (`>= 4.5:1`) contrast, matching `THEME_COLORS` hex values, and `:root` Claude defaults.
- **Zero persistence & CSP:** Never introduce `localStorage`, `sessionStorage`, IndexedDB, cookies, CDN URLs, or `eval`-based webpack devtools. Keep `EXPECTED_CSP` in `TestFixtures.kt` synced with `index.html`. These constraints are verified statically by `DistributionIntegrityTest` and `.github/workflows/quality-checks.yml`, and dynamically by `ReaderAppE2eTest`.
- **Dependencies & repositories:** Keep all Kotlin, JetBrains Markdown, JUnit 5, and Playwright versions pinned in `gradle/libs.versions.toml`, and resolve artifacts through Google's Maven Central mirror configured in `settings.gradle.kts` / `build.gradle.kts` rather than calling `mavenCentral()`.
