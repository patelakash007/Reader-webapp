# AGENTS.md

Read this before reviewing, changing, or fixing anything in **Reader Webapp**.

## Purpose & Communication
- **Personal reader web-app** built for daily phone reading by a **non-coder**.
- Explain changes and trade-offs in **plain, short, jargon-free English**.
- Keep the repo lean: **no release tags, no GitHub Releases, no version strings, and no heavy tooling**.

---

## Fast File Map

| Job | Files |
| --- | --- |
| App entry | `index.html`, `script.js`, `src/app.mjs` |
| Shared state, DOM, UI, legacy storage wipe | `src/core/{state,dom,utils,ui,storage}.mjs` |
| 20 color presets & `0.50`/`0.30` paper texture | `src/themes/{presets,theme-applier,carousel}.mjs`, `styles/themes.css` |
| Markdown, HTML-to-Markdown import, text decode | `src/parser/{markdown,html-import,text-decode}.mjs` |
| Reading view, async render, mobile sheet | `src/reader/{index,renderer,navigation}.mjs`, `styles/reader.css` |
| 3-tab Settings drawer & Ember typography | `src/settings/{index,drawer,typography}.mjs`, `styles/settings.css` |
| Share Target, Paste & Read, files, Install/Update | `src/pwa/{index,share-and-files,install-update}.mjs`, `sw.js`, `manifest.webmanifest` |
| Read Aloud (TTS), voice picker, audio bar & speed | `src/tts/{index,core,engine,bar}.mjs`, `styles/audio.css` |
| Base & landing styles | `styles/{main,base,landing}.css` |
| Feature tests & static checks | `tests/{privacy,parser,themes,settings,reader,pwa,tts}.test.js`, `scripts/{check-syntax,validate-pwa}.js` |

*(Adding a new `.mjs` or `.css` file requires importing it from `src/app.mjs` or `styles/main.css` AND listing it in `APP_SHELL` inside `sw.js` — `npm test` enforces reachability and two-way cache parity automatically.)*

---

## Non-Negotiable Core Rules

Never remove, weaken, or violate any of these unless the owner explicitly asks:

1. **No Storage:** Nothing is ever saved — zero `localStorage`, `sessionStorage`, `indexedDB`, cookies, accounts, or saved preferences. Everything lives strictly in memory and starts fresh every time. (`src/core/storage.mjs` only deletes old legacy keys on boot.)
2. **No History:** No reading history, no saved documents, no bookmarks. Strip incoming Android Share query parameters (`share_title`, `share_text`, `share_url`) from the URL immediately via `history.replaceState` (even when blank).
3. **No Third-Party Servers:** Zero CDNs, zero external fonts/scripts/URLs, zero analytics, zero backend, and strict CSP (`default-src 'self'`).
4. **No Libraries & No Dependencies:** Zero npm dependencies, zero frameworks, zero build step. Plain HTML + CSS + ES modules only. *(`vendor/marked.esm.mjs` is the only existing local offline parser — never add new libraries.)*
5. **No Internet Required (Offline-First):** After the first visit, the entire app works 100% offline via the network-first Service Worker (`sw.js`) with a single plain cache name (`reader-webapp-shell`). Online visits automatically refresh cached files.

---

## Locked-In Features

- **Paper Texture Overlay:** Keep the noise texture overlay at **`0.50` on Light themes** and **`0.30` on Dark themes** (`body::before` at `z-index: 100` in `styles/themes.css`). Never dim or remove it.
- **20 Color Presets (10 Light + 10 Dark):** Defined in `src/themes/presets.mjs` and `styles/themes.css`. Presets change **colors only** (background, card, text ink, accent, `--on-accent`, `--ui-positive`, `--ui-error`, top bar) and pass WCAG AAA body contrast (`>= 7:1`) plus AA UI/error/selection contrast (`>= 4.5:1`). Every preset uses **Ember's locked typography** (`editorial` serif, `medium` size, `1.80` line height, `-0.01` spacing, `24px` margins, `680px` max width, `font-size-adjust: 0.528`) and preserves user-chosen text size and sliders when switching themes.
- **Compact 3-Tab Settings:** Exclusive `Theme` · `Text` · `Listen` tabs with live slider readouts, honest mobile margin cap (`48px`), 1-tap `Reset`, and quick TTS speed chips synced with the floating audio bar.
- **Useful PWA Controls:**
  - **Share to Reader** via `share_target` in `manifest.webmanifest`.
  - **1-tap `Paste & Read`** button.
  - **Open local `.md`, `.txt`, `.html` files in memory** (file picker, drag-and-drop, and `file_handlers` / `launchQueue`) with linear-time HTML-to-Markdown cleaning.
  - **Install App** button and top-placed **New update ready — Refresh** banner (never overlapping bottom controls).
- **Read Aloud (TTS):** Play, Pause, Stop, local-only voice picker (`localService === true`), speed slider + chips + floating audio bar speed cycle, synchronized word highlighting, auto-scroll, tap-any-word-to-speak, and clean pause on external audio interruptions. Stop with a clear message if a local voice is unavailable or rejected; never fall back to the browser's default voice.
- **Safe Markdown:** Headings, lists, blockquotes, scrollable tables, code blocks, and links. Escape raw HTML, block unsafe URL schemes (`javascript:`, `data:`, `vbscript:`, `file:`, `blob:`, `//`), preserve valid percent-encoded links (`%20`, `%C3%A9`, `%26`), keep `#anchor`/`mailto:` links native, and render images as safe `[Image: alt]` placeholders.

---

## Personal App Discipline (No Over-Engineering)

This is a **personal, practical reading app** — **not** an enterprise SaaS codebase.

- **Fix real bugs only:**
  1. App crashes, freezes, or layout breaks on mobile/desktop.
  2. Any locked-in feature stops working during normal reading.
  3. Any violation of No Storage, No History, No Third-Party, No Dependencies, or Offline rules.
  4. Real security bugs (e.g., XSS or unsafe script execution from pasted or opened files).
  5. Broken `npm test`.
- **Do NOT chase 1-in-a-million edge cases:** Skip theoretical edge cases, enterprise abstractions, and unrequested rewrites of working code.
- **Be honest in reviews:** If nothing real is broken, say **"No real bugs found"** plainly.
- **Keep files small and modular:** Keep pure logic separate from DOM code, avoid dead CSS/JS, and keep every file focused on one job.

---

## Verification (Before Committing)

Only **Node.js** is needed (zero `npm install`, zero browser downloads):

```sh
npm test
```

*(When changing CSS or layout, also verify visually with `blood-browser`.)*
