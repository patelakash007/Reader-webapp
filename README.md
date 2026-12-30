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
| `npm test` | Full suite: syntax, imports, offline PWA, privacy, parser, themes, settings, reader, and TTS |
| `npm run test:syntax` | JavaScript syntax, ES module imports, and dead-file check |
| `npm run test:pwa` | Manifest, JS/CSS app shell coverage, offline cache, Share Target, and local files |
| `npm run test:privacy` | Zero storage, zero CDNs, strict CSP, and legacy storage cleanup |
| `npm run test:parser` | Safe Markdown, XSS escaping, HTML import cleaner, text decoding, and size limits |
| `npm run test:themes` | 20 Light/Dark presets, Ember locked typography, `0.50`/`0.30` texture, and color-only switching |
| `npm run test:settings` | Range step alignment, 3-tab drawer switching, and 1-tap Reset |
| `npm run test:reader` | Entry wiring, state defaults, and `goBack` DOM cleanup |
| `npm run test:tts` | Text chunking, voice sorting, DOM tokenization, playback state machine, and audio bar |

---

## Project layout

```text
Reader-webapp/
├── index.html                    # Landing view, reader view, and 3-tab settings
├── script.js                     # Module entry loader
├── sw.js                         # Network-first offline service worker
├── manifest.webmanifest          # PWA metadata, share_target, and file_handlers
├── icons/                        # App icons (standard and maskable)
├── vendor/marked.esm.mjs         # Local Markdown parser
├── styles/
│   ├── main.css                  # CSS entry point
│   ├── themes.css                # 20 Light/Dark presets + 0.50/0.30 noise texture
│   ├── base.css                  # Reset, scrollbar, focus states, status, loader, update banner
│   ├── landing.css               # Landing screen, buttons, drag-and-drop overlay
│   ├── reader.css                # Reading view, Markdown typography, progress bar, back button
│   ├── settings.css              # 3-tab Settings drawer, carousel, sliders, mobile sheet
│   └── audio.css                 # Floating audio bar and TTS word highlight
├── src/
│   ├── app.mjs                   # Thin app bootstrap
│   ├── core/                     # state, dom, utils, ui, legacy storage cleanup
│   ├── themes/                   # presets data, theme-applier, swipeable carousel
│   ├── parser/                   # markdown renderer, html-import cleaner, text-decode
│   ├── reader/                   # reader index, async renderer, mobile sheet navigation
│   ├── settings/                 # settings index, 3-tab drawer, locked typography & reset
│   ├── pwa/                      # pwa index, share-and-files, install-update
│   └── tts/                      # tts index, core chunking/tokens, speech engine, audio bar
├── scripts/                      # Syntax, import/dead-file, and PWA cache checks
├── tests/                        # One focused test file per feature
└── .github/workflows/            # GitHub Actions quality checks
```

---

## License

MIT. See [LICENSE](LICENSE).
