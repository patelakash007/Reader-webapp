# Reader

A clean, distraction-free personal reading app for your phone and browser — made for comfortably reading long AI responses (like Deep Research), LessWrong articles, X articles, and tech blogs without clutter or ads.

**Live web app:** https://patelakash007.github.io/Reader-webapp/

---

## What It Does

- **Clean Markdown reading:** Paste any plain text or Markdown (up to 1,000,000 characters) and read it with clean headings, lists, tables, quotes, code blocks, and links.
- **20 reading presets (10 Light, 10 Dark):** Each preset combines a font style, text color, and background color. Swipe left or right to switch presets effortlessly.
- **Overlay settings panel:** Tap the settings button anytime to change presets, Light/Dark mode, text size (`S`–`XL`), line height, letter spacing, margins, and speech settings.
- **Read-Aloud (Text-to-Speech):** Play, pause, stop, pick a voice, adjust speed, follow word-by-word highlighting with auto-scroll, or tap any word to start reading from there.
- **Works offline:** Can be installed on your phone like an app (PWA) and opened without internet.
- **100% zero storage:** Nothing is ever saved — no reading history, no accounts, no cookies, no tracking, and no saved settings. Every open starts completely fresh.

---

## Controls

| Action | Desktop | Mobile |
| :--- | :--- | :--- |
| **Switch preset** | Left / Right arrow keys or preset bar | Swipe left or right on the text |
| **Open settings** | Move mouse to top edge, click the page, or press `Tab` | Tap the floating settings button |
| **Go back / close** | Press `Escape` | Tap back, backdrop, or close button |
| **Tap-to-read (TTS)** | Open Speech or start reading, then click any word | Open Speech or start reading, then tap any word |

---

## Project Rules & Docs

- **[AGENTS.md](AGENTS.md)** — Permanent Base specification, planned additions (Math/LaTeX, Footnotes, file uploads, and lightweight Android APK), personal bug bar, and environment rules.
- **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** — Technical architecture details for developers.

---

## Build & Test (Developers)

Built with **Kotlin** (compiled to a lightweight static web app) + HTML/CSS. Requires JDK 21 and Node.js 22 with Yarn enabled (`corepack enable`).

```bash
# Build the web app
./gradlew assembleDist

# Run it locally
python3 -m http.server 8080 --directory build/dist/pwa

# Fast JVM tests
./gradlew :web-app:jvmTest :service-worker:jvmTest

# Headless Chrome tests
./gradlew :web-app:jsBrowserTest :service-worker:jsBrowserTest

# End-to-end Playwright tests (run after assembleDist)
./gradlew assembleDist :e2e-tests:test
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for browser overrides and maintenance checklists, and [AGENTS.md](AGENTS.md) for environment and tooling guidelines.

## License

MIT — see [LICENSE](LICENSE).
