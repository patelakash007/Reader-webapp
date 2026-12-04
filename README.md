# Reader Webapp (Kotlin Multiplatform Web PWA)

A lightweight, local-first browser reader for copied text and Markdown — written in **Kotlin Multiplatform** (compiling to a strict-CSP static Web PWA + Kotlin/JS Service Worker, with JVM & headless browser tests and Kotlin/JVM Playwright E2E coverage).

**Live app:** https://patelakash007.github.io/Reader-webapp/

## Features

- **Pure Kotlin + GFM Markdown engine.** Uses a custom linear-time (`O(n)`) Kotlin block/inline Markdown scanner (`FastMarkdownScanner`) backed by JetBrains' pure-Kotlin Multiplatform `org.jetbrains:markdown` GFM parser (`JetBrainsMarkdownFallback`) for reference-style links and complex nested blocks. Supports ATX/Setext headings (`h1`–`h6`) with deduplicated slugified anchor IDs, smart promotion of standalone uppercase headings, emphasis, strikethrough, inline/fenced/indented code, blockquotes, ordered (`start`) / unordered / nested / task lists, horizontal rules, and horizontally scrollable tables preserving GFM column alignment.
- **Defensive sanitization by default.** Raw HTML is escaped and rendered literally, Markdown images render as `[Image: <alt>]` so zero external image requests occur, and links allow only `http:`, `https:`, `ftp:`, `mailto:`, single-slash root-relative (`/`) paths, and `#` fragment anchors (`javascript:`, `data:`, `vbscript:`, `file:`, `//`, control characters, and HTML-entity-encoded bypasses are rejected). External links include `target="_blank" rel="noopener noreferrer"`. Linear-time (`O(n)`) ReDoS delimiter guards protect against pathological emphasis/bracket inputs.
- **20 WCAG AA reading presets (10 Light, 10 Dark).** Local system font stacks (`sans`, `serif`, `mono`), WCAG AA (`>= 4.5:1`) contrast verified automatically across all 20 themes, `:root` defaults matching `Claude` to prevent cold-load flash, dynamic `<meta name="theme-color">` sync, and seamless cross-mode cycling.
- **Tunable typography & responsive layout.** Adjustable text size (`S`, `M`, `L`, `XL`), line height (`1.4`–`2.6`), letter spacing (`-0.03em`–`0.15em`), and responsive margins (`12px`–`80px`, capped on mobile viewports), auto-hiding desktop/tablet top shelf with exclusive accordion, and accessible mobile bottom sheet (`<= 640px`) with scroll lock, backdrop/handle dismissal, and a `Tab`/`Shift+Tab` focus trap reaching the fixed Close pill (`#mobileFab`).
- **Browser Text-to-Speech (TTS).** Web Speech API state machine with lazy `.reader-chunk` DOM word tokenization, layout-thrash-free word highlighting, reduced-motion- and fast-rate-aware auto-scrolling, click-to-speak, voice deduplication/sorting, speed controls (`0.5x`–`2.5x` + floating player speed chip), 190-character UTF-16-surrogate-safe chunking, fallback estimation timing, desktop keep-alive, and visibility/pagehide recovery.
- **Streaming rendering & offline PWA.** Accepts up to **1,000,000 characters**, paints the first 6,000-character chunk immediately on pastes over 30,000 characters, and streams remaining chunks across animation frames (10 ms budget). A Kotlin/JS Service Worker (`sw.js`) precaches the assembled app shell for offline reopening at both `/` and `/Reader-webapp/`.

### Deliberately out of scope

Reader Webapp stays focused on ephemeral pasted text and Markdown. It has **no** backend, analytics, file uploads, accounts, or persistence (`localStorage`, `sessionStorage`, IndexedDB, and cookies are never written).

## Project Layout

```text
Reader-webapp/
├── .github/workflows/
│   ├── quality-checks.yml          # Gradle KMP build, JVM/JS Browser tests & Playwright E2E
│   └── deploy-pages.yml            # Builds build/dist/pwa/ and deploys to GitHub Pages
├── gradle/
│   ├── libs.versions.toml          # Pinned Kotlin, JetBrains Markdown, JUnit 5 & Playwright versions
│   └── wrapper/                    # Gradle 8.14.4 wrapper
├── web-app/                        # Kotlin Multiplatform (jvm + js)
│   └── src/
│       ├── commonMain/kotlin/io/reader/
│       │   ├── core/               # AppConstants, Models, CoreUtils
│       │   ├── markdown/           # FastMarkdownScanner, JetBrainsMarkdownFallback, UrlSanitizer, HeadingSlugifier, ReservedDomIds, MarkdownParser
│       │   └── tts/                # TtsCore, TtsBridges, TtsController
│       ├── jsMain/
│       │   ├── kotlin/io/reader/   # App, Main, DomElements, UiController, SettingsController, PresetCarouselController, ReaderController, ReaderRenderer, ReaderNavigation, BrowserTtsAdapter, DomTokenizer
│       │   └── resources/          # index.html (strict CSP), style.css, manifest.webmanifest, icons/
│       ├── commonTest/kotlin/      # Shared core, Markdown/XSS/ReDoS, and TTS unit + stress tests
│       └── jvmTest/kotlin/         # DistributionIntegrityTest (CSP, no-CDN, 48 IDs, 20 themes WCAG AA >= 4.5:1)
├── service-worker/                 # Kotlin Multiplatform (jvm + js webworker -> sw.js)
│   └── src/
│       ├── commonMain/kotlin/io/reader/sw/ # ServiceWorkerConfig, ServiceWorkerLogic
│       ├── jsMain/kotlin/io/reader/sw/     # ServiceWorkerEntry
│       └── commonTest/kotlin/io/reader/sw/ # ServiceWorkerLogicTest
├── e2e-tests/                      # Kotlin/JVM JUnit 5 + Playwright opaque-box E2E suite
│   └── src/test/kotlin/io/reader/e2e/
│       ├── harness/                # LocalPwaServer (/ & /Reader-webapp/), PlaywrightSupport, TestFixtures
│       └── ReaderAppE2eTest.kt     # End-to-end desktop, mobile, XSS/ReDoS, streaming, TTS & offline SW checks
├── docs/ARCHITECTURE.md
├── build.gradle.kts
├── settings.gradle.kts
├── CONTRIBUTING.md
└── LICENSE
```

## Build & Run Locally

Requires **JDK 21** and **Node.js 22 + Yarn** (used by Kotlin/JS webpack and Karma).

```bash
# Assemble the production static PWA bundle into build/dist/pwa/
./gradlew assembleDist

# Serve locally over HTTP
python3 -m http.server 8080 --directory build/dist/pwa
```

Open http://localhost:8080/ in your browser.

## Testing & Verification

```bash
# Run JVM unit, Markdown/XSS/ReDoS, TTS, WCAG AA contrast & integrity tests
./gradlew :web-app:jvmTest :service-worker:jvmTest

# Run headless Chrome Karma tests for Kotlin/JS targets
./gradlew :web-app:jsBrowserTest :service-worker:jsBrowserTest

# Build distribution and run full Kotlin/JVM Playwright E2E regression suite
./gradlew assembleDist :e2e-tests:test
```

## License

MIT. See [LICENSE](LICENSE).
