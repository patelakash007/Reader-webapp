# AGENTS.md

Read this before reviewing, changing, or fixing anything in **Reader Webapp**.

## Purpose & Communication
- **Personal reader web-app** built for daily reading on a phone by a **non-coder**.
- Explain changes and trade-offs in **plain, short, jargon-free English**.
- Keep the repo simple: **no version numbers, no Git tags, and no GitHub Releases**.

---

## Non-Negotiable Core Rules

Never remove, weaken, or violate any of these unless the owner explicitly asks:

1. **No Storage:** Literally nothing is ever saved — zero `localStorage`, `sessionStorage`, `indexedDB`, cookies, accounts, or saved preferences. Everything lives strictly in memory and starts fresh every time.
2. **No History:** No reading history, no saved documents, no bookmarks, and strip Android Share query params from the URL immediately after loading.
3. **No Third-Party Servers:** Zero CDNs, zero external fonts/scripts, zero analytics, zero backend, and strict CSP (`default-src 'self'`).
4. **No Libraries & No Dependencies:** Zero npm dependencies, zero frameworks, zero build step, zero Playwright/Chromium. Plain HTML + CSS + ES modules only. *(Do not add any new libraries; `vendor/marked.esm.mjs` is the only existing local offline file.)*
5. **No Internet Required (Offline-First):** After the first load, the entire app works 100% offline via the Service Worker (`sw.js`). Bump `CACHE_NAME` in `sw.js` (and `tests/test_pwa.js`) whenever changing app files so phones pick up updates cleanly.

---

## Locked-In Features

- **Textured UI:** Keep the noise texture overlay at **`0.60` on Light themes** and **`0.30` on Dark themes** (`body::before` at `z-index: 100` in `style.css`). Never dim or remove it.
- **20 Reading Presets (10 Light + 10 Dark):** All presets live in `src/constants.mjs` and `style.css`, sharing the exact same size and spacing (`medium`, line `1.80`, spacing `-0.01`, margin `24px`, max-width `680px`) plus optically normalized font height (`font-size-adjust: 0.528` and `text-size-adjust: 100%`) while changing font voice and colors cleanly — without overriding the user's chosen size/sliders when switching presets.
- **Clean, Short 3-Tab Settings:** Compact `Theme` · `Text` · `Listen` tabs with live slider values, 1-tap `Reset`, and quick TTS speed chips. Keep Settings short and clutter-free.
- **Useful PWA Controls:**
  - **Phone Share (`Share to Reader`)** via `share_target` in `manifest.webmanifest`.
  - **1-tap `Paste & Read`** button.
  - **Open local `.md`, `.txt`, `.html` files in memory** (button, drag-and-drop, and `file_handlers` / `launchQueue`) — HTML cleaned safely into Markdown.
  - **Install App** button and **New update ready — Refresh** banner.
- **Read Aloud (TTS):** Play, Pause, Stop, voice picker, speed slider + quick chips, synced word highlighting, auto-scroll, and tap-any-word-to-speak.
- **Safe Markdown:** Escape raw HTML, block unsafe URLs (`javascript:`, etc.), and show safe `[Image: alt]` placeholders.

---

## Engineering Discipline (No Over-Engineering)

This is a **personal, practical reading app** — **not** an enterprise or production-grade SaaS product.

- **Fix real bugs only:**
  1. App crashes, freezes, or breaks on the phone.
  2. Any locked-in feature stops working during normal reading.
  3. Any violation of No Storage, No History, No Third-Party, No Dependencies, or Offline rules.
  4. Real security bugs (e.g., XSS / script execution from pasted or opened files).
  5. Broken `npm test`.
- **Do NOT chase 1-in-a-million edge cases:** Ignore microscopic spec edge cases, theoretical scaling concerns, or unrequested refactors/rewrites of working code.
- **Honest reviews:** When asked to review, if nothing real is broken, say **"No real bugs found"** plainly — never invent minor issues.
- **Keep code minimal and direct:** Don't add abstractions, build tools, or heavy test runners.

---

## Verification (Before Committing)

Only **Node.js** is needed (no `npm install`, no browser downloads):

```sh
npm test
```

*(Optionally check UI visually with `blood-browser` when editing CSS/layout.)*
