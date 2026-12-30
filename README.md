# Reader Webapp

A calm, distraction-free personal reading app for long AI replies, essays, articles, and notes — built as a lightweight offline PWA with a paper-textured UI, 20 handcrafted themes, and **zero storage**.

**Live app:** https://patelakash007.github.io/Reader-webapp/

---

## Features

- **Open text in one tap:**
  - **Paste & Read** — read directly from your clipboard.
  - **Paste manually** — paste plain text or Markdown (up to 1,000,000 characters).
  - **Share to Reader** — when installed on Android, share text from any app straight into Reader.
  - **Open local files in memory** — pick, drag-and-drop, or open `.md`, `.markdown`, `.txt`, `.html`, or `.htm` files from your device. Saved HTML pages are cleaned automatically into safe Markdown.
- **20 Color Presets with Paper Texture:**
  - **10 Light:** Linen, Atelier, Vellum, Broadsheet, Botanical, Saffron, Porcelain, Wisteria, Draft, Inkwell
  - **10 Dark:** Ember, Obsidian, Espresso, Abyss, Canopy, Velvet, Terminal, Fjord, Mulberry, Beacon
  - Warm paper-grain texture (`0.50` Light / `0.30` Dark), color-matched accents and text selection contrast, swipeable preset carousel, and Light/Dark switch.
  - **Locked Editorial Typography:** Every preset shares Ember's serif typography (`medium`, `1.80` line height, `-0.01` spacing, `24px` margins, `680px` max width). Switching presets changes colors only and keeps your chosen size and sliders.
- **Short 3-Tab Settings (`Theme` · `Text` · `Listen`):**
  - **Theme:** Light/Dark toggle and swipeable 20-preset carousel with live swatches.
  - **Text:** `S` / `M` / `L` / `XL` sizes, live **Line**, **Spacing**, and **Margins** sliders, and a 1-tap **Reset** button.
  - **Listen:** Built-in browser **Read Aloud** (TTS) with voice selector, speed slider, synced quick speed chips (`0.8x`, `1.0x`, `1.5x`, `2.0x`), floating audio bar, synchronized word highlighting, auto-scroll, and tap-any-word-to-speak.
- **Safe Markdown:** Supports headings, lists, blockquotes, scrollable tables, inline/block code, links, and emphasis. Raw HTML is escaped as literal text, unsafe URLs are blocked, and images render as safe `[Image: alt]` placeholders.
- **Offline-Ready PWA:** Works 100% offline after the first visit, offers an **Install App** button when supported, and shows a **New update ready — Refresh** banner whenever a fresh update arrives.

---

## Privacy & Independence

Everything runs strictly in browser memory:

- **Zero storage** — no accounts, no cookies, no `localStorage`, no `sessionStorage`, and no IndexedDB.
- **Zero history** — closing or reloading starts completely fresh, and incoming Android Share query params are stripped from the address bar immediately.
- **Zero third-party servers** — zero external URLs, CDNs, fonts, analytics, or backends, enforced with a strict Content Security Policy (`default-src 'self'`).
- **Zero dependencies & zero build step** — plain HTML, modular CSS, and native ES modules (with `vendor/marked.esm.mjs` bundled locally).

---

## Run Locally

Serve the repository with any static HTTP server (so ES modules and the service worker run properly):

```bash
git clone https://github.com/patelakash007/Reader-webapp.git
cd Reader-webapp
python3 -m http.server 8080
```

Then open `http://localhost:8080/`.

---

## Tests

Only **Node.js** is required (no `npm install` needed):

```bash
npm test
```

| Command | What it verifies |
| --- | --- |
| `npm test` | Full suite: syntax, reachability, PWA cache parity, and all 7 feature test suites |
| `npm run test:syntax` | JS syntax, ES module imports/exports, and zero dead/unreachable JS or CSS files |
| `npm run test:pwa` | Manifest, two-way `sw.js` `APP_SHELL` parity, offline cache, Share URL stripping, and local files |
| `npm run test:privacy` | Strict CSP, zero external URLs, zero browser storage, and legacy storage cleanup |
| `npm run test:parser` | Safe Markdown, GFM tables, XSS & link sanitization, HTML import cleaner, and text decoding |
| `npm run test:themes` | 20 Light/Dark presets, locked Ember typography, `0.50`/`0.30` texture, selection contrast, and color-only switching |
| `npm run test:settings` | Range step alignment, exclusive 3-tab switching, honest mobile margin readout, and 1-tap Reset |
| `npm run test:reader` | Entry wiring, input validation, and `goBack` DOM/focus cleanup |
| `npm run test:tts` | Text chunking, voice sorting, DOM tokenization, playback state machine, interrupt pause, and speed chip sync |

---

## Architecture

```text
Reader-webapp/
├── index.html                  # Page structure (landing view, reader view, 3-tab settings)
├── script.js                   # ES module bootstrap loader
├── sw.js                       # Network-first offline service worker (plain cache)
├── manifest.webmanifest        # PWA manifest, share_target, and file_handlers
├── icons/                      # Standard and maskable PWA icons
├── vendor/marked.esm.mjs       # Local offline Markdown parser
├── styles/
│   ├── main.css                # Entry file importing all 6 CSS modules
│   ├── themes.css              # 20 Light/Dark color themes + 0.50/0.30 noise texture
│   ├── base.css                # Reset, scrollbar, selection, focus rings, status, loader, update banner
│   ├── landing.css             # Paste screen, action buttons, drag-and-drop overlay
│   ├── reader.css              # Reading typography, Markdown blocks/tables, progress bar, back button
│   ├── settings.css            # 3-tab Settings capsule, carousel, sliders, mobile bottom sheet
│   └── audio.css               # TTS word highlight and floating audio bar
├── src/
│   ├── app.mjs                 # Thin startup file wiring all feature modules
│   ├── core/                   # state, dom, utils, ui, legacy storage cleanup
│   ├── themes/                 # presets data, theme-applier, swipeable carousel
│   ├── parser/                 # markdown renderer, html-import cleaner, text-decode
│   ├── reader/                 # reader lifecycle, async chunked renderer, mobile sheet navigation
│   ├── settings/               # settings wiring, 3-tab drawer, Ember typography & reset
│   ├── pwa/                    # PWA wiring, share/paste/files, install & update banner
│   └── tts/                    # TTS wiring, chunking/tokenizing core, speech engine, audio bar & speed
├── scripts/                    # Syntax/dead-file and two-way PWA cache validation
├── tests/                      # One focused test file per feature
└── .github/workflows/          # GitHub Actions quality checks
```

---

## License

MIT. See [LICENSE](LICENSE).
