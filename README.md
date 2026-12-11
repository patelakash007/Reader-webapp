# Reader Webapp (Kotlin Multiplatform Web PWA)

A lightweight, local-first browser reader for copied text and Markdown — written in **Kotlin Multiplatform** (compiling to a strict-CSP static Web PWA + Kotlin/JS Service Worker, with JVM & headless browser Karma tests and Kotlin/JVM Playwright E2E coverage).

**Live app:** https://patelakash007.github.io/Reader-webapp/

## Features

- **Pure Kotlin + GFM Markdown engine.** Uses a custom linear-time (`O(n)`) Kotlin block/inline Markdown scanner (`FastMarkdownScanner`) backed by JetBrains' pure-Kotlin Multiplatform `org.jetbrains:markdown` GFM parser (`JetBrainsMarkdownFallback`) for reference-style links (including compact `[id]:url` and `\r`-delimited definitions), bare URL/email autolinks, link titles, raw HTML blocks, indented code blocks, and complex nested blocks, with inline fallback isolation so headings and table cells never emit unintended nested blocks. Supports ATX/Setext headings (`h1`–`h6`) with deduplicated slugified anchor IDs, smart promotion of standalone uppercase headings, emphasis, strikethrough, inline/fenced/indented code, blockquotes, ordered (`start`) / unordered / nested / task lists, horizontal rules, horizontally scrollable tables preserving GFM column alignment, and bare/angle-bracket URL & email autolinks (including uppercase `HTTP`/`WWW`) while rejecting empty-host URLs, preventing nested `<a>` tags, and never linkifying URLs inside escaped HTML or image placeholders.
- **Defensive sanitization by default.** Raw HTML blocks and inline tags (including comments, CDATA, processing instructions, and declarations) are matched strictly and escaped literally without swallowing inline Markdown in non-tag `<...>` text; Markdown images render as `[Image: <alt>]` so zero external image requests occur; and links allow only `http:`, `https:`, `ftp:`, `mailto:`, single-slash root-relative (`/`) paths, and `#` fragment anchors (`javascript:`, `data:`, `vbscript:`, `file:`, `//`, control characters, `<`, unpaired UTF-16 surrogates, and HTML-entity-encoded bypasses are rejected, with angle-bracket autolink display text rendering entities literally). External links include `target="_blank" rel="noopener noreferrer"`. Linear-time (`O(n)`) ReDoS guards protect emphasis, bracket, inline-HTML, and quote scanning.
- **20 WCAG AA reading presets (10 Light, 10 Dark).** Local system font stacks (`sans`, `serif`, `mono`), WCAG AA (`>= 4.5:1`) contrast verified automatically across all 20 themes, `:root` defaults matching `Claude` to prevent cold-load flash, dynamic `<meta name="theme-color">` sync, and seamless cross-mode cycling via carousel drag/arrows, swipe gestures, or unmodified `ArrowLeft`/`ArrowRight` shortcuts.
- **Tunable typography & responsive layout.** Adjustable text size (`S`, `M`, `L`, `XL`), line height (`1.4`–`2.6`), letter spacing (`-0.03em`–`0.15em`), and responsive margins (`12px`–`80px`, capped on mobile viewports), auto-hiding desktop/tablet top shelf with exclusive accordion, `Escape` cascade (close sheet → blur toolbar form control → clear selection → return to paste view), and accessible mobile bottom sheet (`<= 640px`) with scroll lock, collapsed-section pointer isolation, backdrop/handle dismissal, a `Tab`/`Shift+Tab` focus trap reaching the fixed Close pill (`#mobileFab`), and safe focus restoration on collapse.
- **Browser Text-to-Speech (TTS).** Web Speech API state machine with lazy `.reader-chunk` DOM word tokenization, hover-ahead pre-tokenization without skipping chunks, layout-thrash-free word highlighting, reduced-motion- and fast-rate-aware auto-scrolling, click-to-speak (enabled only when Web Speech is supported, ignoring in-document links/buttons), BCP-47 locale-normalized voice matching & deduplication/sorting, immediate voice-poll cancellation on `voiceschanged`, speed controls (`0.5x`–`2.5x` slider + floating player speed chip cycling `0.8x`–`2.0x`), 190-character UTF-16-surrogate-safe chunking, fallback estimation timing when `onboundary` is unavailable, active utterance GC retention, desktop keep-alive, and paused-utterance / visibility / `pagehide` recovery.
- **Streaming rendering & offline PWA.** Accepts up to **1,000,000 characters**, wraps documents over 10,000 characters in `.reader-chunk` blocks for lazy TTS, paints the first 6,000-character chunk immediately on pastes over 30,000 characters, and streams remaining 18,000-character chunks across animation frames (10 ms budget); documents with reference-style link definitions fall back to a single-pass GFM render (showing the loading overlay above 30,000 characters). A Kotlin/JS Service Worker (`sw.js`) precaches the assembled app shell for offline reopening at both `/` and `/Reader-webapp/`.

### Deliberately out of scope

Reader Webapp is a personal, 100% stateless reader. It has **no** backend, analytics, accounts, or persistence (`localStorage`, `sessionStorage`, IndexedDB, and cookies are never written). See [AGENTS.md](AGENTS.md) for the full Permanent Base and personal rules.

## Controls & Shortcuts

| Action | Desktop / Keyboard | Mobile / Touch |
| --- | --- | --- |
| Cycle reading preset | Unmodified `ArrowLeft` / `ArrowRight` (outside interactive controls or inside the carousel), carousel arrows, card click, or drag | Swipe horizontally on reader prose (ignored on links, code blocks, tables, and controls) or preset carousel |
| Dismiss / go back | `Escape` (blurs focused toolbar control → clears text selection → returns to paste view) | Tap backdrop, sheet handle, Close pill, or `Escape` to collapse sheet |
| Reveal top settings shelf | Move pointer near top edge, tap prose, or press `Tab` | Tap floating settings FAB (`#mobileFab`) |
| Click-to-speak | When Web Speech is supported, open **Speech (TTS)** or start playback, then click any word | When Web Speech is supported, open **Speech (TTS)** or start playback, then tap any word |

## Project Layout

```text
Reader-webapp/
├── .github/workflows/
│   ├── quality-checks.yml          # CSP/no-CDN check, Gradle KMP build, JVM/Karma tests & Playwright E2E
│   └── deploy-pages.yml            # Deploys build/dist/pwa/ to GitHub Pages after Quality checks pass on main
├── gradle/
│   ├── libs.versions.toml          # Pinned Kotlin, JetBrains Markdown, JUnit 5 & Playwright versions
│   └── wrapper/                    # Gradle 8.14.4 wrapper
├── web-app/                        # Kotlin Multiplatform (jvm + js)
│   ├── karma.config.d/             # Headless Chrome no-sandbox launcher & CHROME_BIN discovery
│   ├── webpack.config.d/           # Strict-CSP (devtool=false) & publicPath='auto' config
│   └── src/
│       ├── commonMain/kotlin/io/reader/
│       │   ├── core/               # Constants (AppConstants), Models, Utils (CoreUtils)
│       │   ├── markdown/           # FastMarkdownScanner, JetBrainsMarkdownFallback, UrlSanitizer, HeadingSlugifier, ReservedDomIds, MarkdownParser
│       │   └── tts/                # TtsCore, TtsBridges, TtsController
│       ├── jsMain/
│       │   ├── kotlin/io/reader/   # App, Main, DomElements, UiController, SettingsController, PresetCarouselController, ReaderController, ReaderRenderer, ReaderNavigation, BrowserTtsAdapter, DomTokenizer, WebSpeechExternals
│       │   └── resources/          # index.html (strict CSP), style.css, manifest.webmanifest, icons/
│       ├── commonTest/kotlin/      # Shared core, Markdown/XSS/ReDoS, and TTS unit + stress tests
│       ├── jsTest/kotlin/          # Browser DOM tests (DomTokenizerTest, UiControllerTest) via Karma
│       └── jvmTest/kotlin/         # DistributionIntegrityTest (CSP, no-CDN, 48 IDs, APP_SHELL sync, 20 themes WCAG AA >= 4.5:1, zero persistence)
├── service-worker/                 # Kotlin Multiplatform (jvm + js webworker -> sw.js)
│   ├── karma.config.d/             # Headless Chrome no-sandbox launcher & CHROME_BIN discovery
│   ├── webpack.config.d/           # target='webworker' & strict-CSP (devtool=false) config
│   └── src/
│       ├── commonMain/kotlin/io/reader/sw/ # ServiceWorkerConfig, ServiceWorkerLogic
│       ├── jsMain/kotlin/io/reader/sw/     # ServiceWorkerEntry
│       └── commonTest/kotlin/io/reader/sw/ # ServiceWorkerLogicTest
├── e2e-tests/                      # Kotlin/JVM JUnit 5 + Playwright opaque-box E2E suite
│   └── src/test/kotlin/io/reader/e2e/
│       ├── harness/                # LocalPwaServer (/ & /Reader-webapp/), PlaywrightSupport, TestFixtures
│       └── ReaderAppE2eTest.kt     # End-to-end desktop, mobile, XSS/ReDoS, streaming, TTS & offline SW checks
├── AGENTS.md                       # Permanent Base specification, personal bug bar & environment rules
├── docs/ARCHITECTURE.md
├── build.gradle.kts
├── gradle.properties               # Gradle parallel/cache settings, JVM memory & Yarn flag
├── settings.gradle.kts
└── LICENSE
```

## Build & Run Locally

Requires **JDK 21** and preinstalled **Node.js 22 + Yarn** (enable Yarn via `corepack enable`; Gradle 8.14.4 + Kotlin 2.4.21 are configured to reuse the system Node/Yarn rather than downloading their own).

```bash
# Assemble the production static PWA bundle into build/dist/pwa/
./gradlew assembleDist

# Serve locally over HTTP
python3 -m http.server 8080 --directory build/dist/pwa
```

Open http://localhost:8080/ in your browser.

## Testing & Verification

```bash
# Run JVM unit, Markdown/XSS/ReDoS, TTS, Service Worker, WCAG AA contrast & distribution integrity tests
./gradlew :web-app:jvmTest :service-worker:jvmTest

# Run headless Chrome Karma tests for Kotlin/JS targets (shared commonTest + jsTest DOM suites)
./gradlew :web-app:jsBrowserTest :service-worker:jsBrowserTest

# Build distribution and run full Kotlin/JVM Playwright E2E regression suite
./gradlew assembleDist :e2e-tests:test
```

See [AGENTS.md](AGENTS.md) for the Permanent Base, personal bug bar, and environment rules, and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for architecture details.

## License

MIT. See [LICENSE](LICENSE).
