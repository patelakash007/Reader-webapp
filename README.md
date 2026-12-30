# Reader Webapp

A calm, distraction-free reading app for long AI replies, articles, essays, and notes — built as a lightweight offline PWA with a warm paper-textured UI and **zero storage**.

**Open the app:** https://patelakash007.github.io/Reader-webapp/

---

## What it does

- **Open text your way:**
  - **Paste & Read** — one tap to read straight from your clipboard.
  - **Paste manually** — paste plain text or Markdown (up to 1,000,000 characters).
  - **Share to Reader** — when installed on Android, share text from any app directly into Reader.
  - **Open local files in memory** — pick or drag-and-drop `.md`, `.markdown`, `.txt`, `.html`, or `.htm` files (or open them from Android Files). Saved web pages are cleaned automatically into safe Markdown.
- **Compact 3-tab Reading Settings:**
  - **Theme** — 20 redesigned color presets (**10 Light:** Linen, Atelier, Vellum, Broadsheet, Botanical, Saffron, Porcelain, Wisteria, Draft, Inkwell · **10 Dark:** Ember, Obsidian, Espresso, Abyss, Canopy, Velvet, Terminal, Fjord, Mulberry, Beacon) with swatch previews, a swipeable carousel, Light/Dark switcher, and `0.50` Light / `0.30` Dark paper-grain texture. Presets change colors only — font style, size, and spacing stay consistently locked to Ember's Editorial Serif typography.
  - **Text** — `S` / `M` / `L` / `XL` sizes, live **Line**, **Spacing**, and **Margins** sliders, and a 1-tap **Reset** button. Your chosen size and spacing stay preserved when switching presets.
  - **Listen** — built-in browser Read Aloud (TTS) with voice selection, speed slider, quick speed chips (`0.8x`, `1.0x`, `1.5x`, `2.0x`), synchronized word highlighting, auto-scroll, and tap-any-word-to-speak.
- **Safe Markdown rendering:** Supports headings, lists, blockquotes, tables, code blocks, links, and emphasis. Raw HTML is escaped as text, unsafe link schemes are blocked, and images display safe `[Image: alt]` placeholders.
- **Offline-ready PWA:** Works offline after the first visit, offers an **Install App** button when supported, and shows a **New update ready — Refresh** banner whenever a fresh update is cached.

---

## Privacy & Zero Storage

Everything runs strictly in your browser's memory:

- **Nothing is saved** — no accounts, no backend, no analytics, no cookies, no `localStorage`, no `sessionStorage`, and no IndexedDB.
- **Starts fresh every time** — closing or reloading clears your text and resets preferences.
- **Zero external CDNs** — all scripts, styles, icons, and the Markdown parser are bundled locally with a strict Content Security Policy.
- **Shared text stays clean** — incoming Android Share parameters are stripped from the address bar immediately after loading.

---

## Run locally

No build step or package installation is needed. Serve the folder with any static HTTP server:

```bash
git clone https://github.com/patelakash007/Reader-webapp.git
cd Reader-webapp
python3 -m http.server 8080
```

Then open `http://localhost:8080/` in your browser. *(Use a local server rather than `file://` so ES modules and the service worker work properly.)*

---

## Tests

Only **Node.js** is required — zero npm dependencies and no browser downloads:

```bash
npm test
```

| Command | What it checks |
| --- | --- |
| `npm test` | Full suite: syntax, imports, PWA shell, unit, regression, stress, and storage tests |
| `npm run test:syntax` | JavaScript syntax and ES module import graph |
| `npm run test:pwa` | Manifest, app shell, service worker, Share Target, and local file helpers |
| `npm run test:unit` | Reader, TTS controller, regression suite, and storage isolation |
| `npm run test:empirical` | Large-document Markdown and 150,000-word TTS highlight performance |
| `npm run test:storage` | Legacy browser-storage cleanup and isolation |
| `npm run lint` | ESLint check across `src/`, `scripts/`, and `tests/` |

---

## Project layout

```text
Reader-webapp/
├── index.html                  # Landing view, reader view, and 3-tab settings
├── style.css                   # 20 themes, paper texture overlay, responsive layout
├── script.js                   # Module entry loader
├── sw.js                       # Offline app-shell service worker
├── manifest.webmanifest        # PWA metadata, share_target, and file_handlers
├── icons/                      # App icons (standard and maskable)
├── vendor/marked.esm.mjs       # Local Markdown parser
├── src/
│   ├── app.mjs                 # App bootstrap
│   ├── pwa.mjs                 # Share target, Paste & Read, local files, install & update banner
│   ├── reader.mjs              # Reader lifecycle and interactions
│   ├── reader-renderer.mjs     # Incremental rendering
│   ├── reader-navigation.mjs   # Mobile sheet dialog and focus trap
│   ├── settings.mjs            # 3-tab settings, typography controls, and reset
│   ├── preset-carousel.mjs     # Touch/mouse/keyboard preset switcher
│   ├── markdown-parser.mjs     # Safe Markdown rendering and link sanitization
│   ├── parser.mjs              # Text decoding and size limits
│   ├── tts.mjs                 # TTS wiring
│   ├── tts-core.mjs            # Text chunking, voices, and word offset lookup
│   ├── tts-controller.mjs      # Playback state machine and highlighting
│   ├── constants.mjs           # Presets, fonts, and limits
│   ├── context.mjs             # In-memory app state
│   ├── dom.mjs                 # DOM references
│   ├── ui.mjs                  # Status messages, loader, and live announcements
│   ├── storage.mjs             # Legacy storage cleanup
│   └── utils.mjs               # Shared helpers
├── scripts/                    # Syntax and PWA validation scripts
├── tests/                      # Automated Node test suites
└── .github/workflows/          # GitHub Actions quality checks
```

---

## License

MIT. See [LICENSE](LICENSE).
