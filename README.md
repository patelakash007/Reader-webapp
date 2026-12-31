# Reader Webapp

A calm, paper-textured personal reading app for long AI replies, essays, articles, and notes — built as a lightweight offline PWA with 20 themes and **zero storage**.

**Open live:** https://patelakash007.github.io/Reader-webapp/

---

## What It Does

- **Four ways to open text (in memory only):**
  - **Paste & Read** — one tap to read straight from your clipboard.
  - **Paste manually** — paste plain text or Markdown (up to 1,000,000 characters).
  - **Share to Reader** — when installed on Android, share text from any app directly into Reader.
  - **Open local files** — pick, drag-and-drop, or launch `.md`, `.markdown`, `.txt`, `.html`, or `.htm` files. Saved web pages are cleaned safely into Markdown (including deeply nested lists).
- **20 Handcrafted Color Presets with Paper Texture:**
  - **10 Light:** Linen, Atelier, Vellum, Broadsheet, Botanical, Saffron, Porcelain, Wisteria, Draft, Inkwell
  - **10 Dark:** Ember, Obsidian, Espresso, Abyss, Canopy, Velvet, Terminal, Fjord, Mulberry, Beacon
  - Warm paper-grain overlay (`0.50` on Light themes, `0.30` on Dark themes) with theme-matched borders, WCAG AAA body text contrast, and WCAG AA contrast for buttons, selections, accents, errors, and success notices.
  - **Locked Ember Typography:** Every preset shares Ember's Editorial Serif typography (`medium` size, `1.80` line height, `-0.01` letter spacing, `24px` margins, `680px` max width). Switching presets changes colors only and keeps your chosen size and sliders.
- **Short 3-Tab Settings (`Theme` · `Text` · `Listen`):**
  - **Theme:** Light/Dark toggle and swipeable 20-preset carousel with live 3-tone color swatches.
  - **Text:** `S` / `M` / `L` / `XL` sizes, live **Line**, **Spacing**, and **Margins** sliders (showing exact applied padding on phones), and a 1-tap **Reset** button.
  - **Listen:** Built-in browser **Read Aloud** (TTS) with local-only voice selection, speed slider, synced quick speed chips (`0.8x`, `1.0x`, `1.5x`, `2.0x`), floating audio bar, synchronized word highlighting, auto-scroll, tap-any-word-to-speak, and clean pause on external audio interruptions. An offline voice must be installed on the device; playback stops with a message if no local voice is available.
- **Safe Markdown Rendering:** Headings, lists, blockquotes, scrollable tables, inline/block code, emphasis, and links. Raw HTML is escaped as literal text, unsafe URL schemes are blocked, valid percent-encoded links (`%20`, `%C3%A9`, etc.) stay intact, internal `#anchor`/`mailto:` links open natively, and images render as safe `[Image: alt]` placeholders.
- **Offline-First PWA:** Works 100% offline after the first visit via a network-first Service Worker (`sw.js`), offers an **Install App** button when supported, and shows a top-placed **New update ready — Refresh** banner whenever a fresh update arrives.

---

## Privacy & Independence

Everything stays strictly in browser memory:

- **Zero storage** — no accounts, no cookies, no `localStorage`, no `sessionStorage`, and no IndexedDB.
- **Zero history** — closing or reloading starts fresh, and incoming Android Share URL parameters are stripped immediately via `history.replaceState`.
- **Zero third-party servers** — zero external URLs, CDNs, fonts, analytics, or backends, enforced with a strict Content Security Policy (`default-src 'self'`).
- **Zero dependencies & zero build step** — plain HTML, modular CSS, and native ES modules (with `vendor/marked.esm.mjs` bundled locally offline).

---

## Run Locally

Serve the repository with any static HTTP server so ES modules and the Service Worker work properly:

```bash
git clone https://github.com/patelakash007/Reader-webapp.git
cd Reader-webapp
python3 -m http.server 8080
```

Then open `http://localhost:8080/`.

---

## Tests

Only **Node.js** is required (no `npm install`, no browser downloads):

```bash
npm test
```

| Command | What it verifies |
| --- | --- |
| `npm test` | Full suite: syntax, dead-file reachability, two-way PWA cache parity, and all 7 feature test suites |
| `npm run test:syntax` | JS syntax, ES module imports/exports, and zero dead/unreachable JS or CSS files |
| `npm run test:pwa` | Manifest fields, two-way `sw.js` `APP_SHELL` parity (`41` entries), offline cache, Share URL stripping, and local files |
| `npm run test:privacy` | Strict CSP, zero external URLs, zero browser storage, and legacy storage cleanup |
| `npm run test:parser` | Safe Markdown, GFM tables, percent-encoded links, XSS blocking, linear-time HTML list import, and text decoding |
| `npm run test:themes` | 20 Light/Dark presets, locked Ember typography, `0.50`/`0.30` texture, WCAG AAA/AA contrast, and color-only switching |
| `npm run test:settings` | Range step alignment, exclusive 3-tab switching, honest mobile margin readout, and 1-tap Reset |
| `npm run test:reader` | Entry wiring, input validation, and `goBack` DOM/focus cleanup |
| `npm run test:tts` | Text chunking, voice sorting, DOM tokenization, playback state machine, external interrupt pause, and speed chip sync |

---

## Modular Layout

```text
Reader-webapp/
├── index.html                  # Landing view, reader view, and 3-tab settings
├── script.js                   # ES module bootstrap loader
├── sw.js                       # Network-first offline service worker (plain cache)
├── manifest.webmanifest        # PWA manifest, share_target, and file_handlers
├── icons/                      # Standard and maskable PNG icons (192x192, 512x512)
├── vendor/marked.esm.mjs       # Local offline Markdown parser
├── styles/                     # 7 modular CSS files (imported via main.css)
│   ├── main.css                # Entry point importing all CSS modules
│   ├── themes.css              # 20 Light/Dark color presets + 0.50/0.30 noise texture
│   ├── base.css                # Reset, scrollbar, selection, focus rings, solid toasts, top update banner
│   ├── landing.css             # Paste screen, action buttons, drag-and-drop overlay
│   ├── reader.css              # Reading typography, Markdown blocks/tables, progress bar, back button
│   ├── settings.css            # 3-tab Settings capsule, carousel, sliders, mobile bottom sheet
│   └── audio.css               # TTS word highlight and floating audio bar
├── src/                        # 25 ES modules grouped by feature
│   ├── app.mjs                 # Thin startup file wiring all feature modules
│   ├── core/                   # state, dom, utils, ui, legacy storage cleanup
│   ├── themes/                 # presets data, theme-applier, swipeable carousel
│   ├── parser/                 # markdown renderer, html-import cleaner, text-decode
│   ├── reader/                 # reader lifecycle, async chunked renderer, mobile sheet navigation
│   ├── settings/               # settings wiring, 3-tab drawer, Ember typography & reset
│   ├── pwa/                    # PWA wiring, share/paste/files, install & update banner
│   └── tts/                    # TTS wiring, chunking/tokenizing core, speech engine, audio bar & speed
├── scripts/                    # Syntax/reachability and two-way PWA cache validators
├── tests/                      # 7 focused feature test suites (1 per domain)
└── .github/workflows/          # GitHub Actions quality checks
```

---

## License

MIT. See [LICENSE](LICENSE).
