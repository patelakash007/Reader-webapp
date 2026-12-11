# Reader App — Permanent Base & Personal Rules (`AGENTS.md`)

> [!IMPORTANT]
> **Read this file first before making any review, plan, or code change.**
> This is a **personal app** built by a non-coder for their own daily reading on their phone and browser. Everything under **Permanent Base** is locked in and must **never** be removed, weakened, or redesigned unless the owner explicitly asks.

---

## 1. Purpose & Audience

- **Owner & sole user:** Built for personal use (not a public multi-user SaaS or enterprise product).
- **Why it exists:** Distraction-free, comfortable reading of long AI responses (e.g., Deep Research), LessWrong articles, X articles, ad-free tech blogs, essays, research papers, and documents.
- **Communication rule:** The owner is a non-coder. Always explain decisions, trade-offs, and changes in plain, jargon-free English.

---

## 2. Permanent Base (Locked-In Requirements)

None of the following may be removed or altered without the owner's explicit permission:

### 2.1 Zero Storage / Zero Memory (100% Strict)
- **Literally nothing is ever saved.**
- No reading history, no saved documents/files, no accounts, no backend, no analytics, no cookies, no `localStorage`, no `sessionStorage`, no IndexedDB, and **not even saved theme/font preferences**.
- Every time the app opens, it starts completely fresh. All pasted text and uploaded files live strictly in memory and vanish when cleared or closed.

### 2.2 Reading Presets & Themes
- At least **10 Light** and **10 Dark** presets.
- Each preset is a complete combination of **font style**, **font color**, and **background color**.

### 2.3 UI & Navigation
- **Overlay Settings UI:** Clicking Settings opens an overlay panel (Bottom Sheet on mobile / Drawer on desktop) containing:
  - Theme & Presets picker
  - Light / Dark mode switcher
  - Font size, line spacing, letter spacing, and margins
  - Read-Aloud (TTS) controls
- **Swipeable Preset Switcher:** Swiping left and right changes presets smoothly.

### 2.4 Reading Formats & Local File Upload
- **Pasted content:** Plain text and **Markdown** (headings, bold/italic, lists, tables, blockquotes, code blocks, links).
- **Rich reading elements:** **Math (LaTeX)** formulas and **Footnotes**.
- **Local in-memory file upload / open:**
  - `.md` / `.markdown`, `.txt` (plus plain-text fallback like `.log`, `.json`, `.csv`)
  - `.html` / `.htm` (saved web articles, cleaned for reading)
  - `.pdf`
  - `.epub`
  - `.docx`
- All files are read 100% locally in memory (never uploaded to any server, never saved to device storage).

### 2.5 Read-Aloud (Text-to-Speech / TTS)
- Play, Pause, Stop, Voice selection, and Speed controls.
- **Word-by-word highlighting** synced with speech.
- **Auto-scroll** to keep the spoken word comfortably in view.
- **Tap-to-jump:** Touching/clicking any word while playing immediately starts reading from that exact word.

### 2.6 Platforms, Language & Lightweight Focus
- **Web-app:** Offline-ready PWA hosted on GitHub Pages.
- **Lightweight Android APK:**
  - Built in **Kotlin**, bundling the exact same offline Web UI inside Android's WebView so there is **only one UI** to maintain and both platforms look and feel identical.
  - Uses native Kotlin for Android TTS, local file opening, and an **automatic in-app updater**.
  - **Automatic In-App Updater:** On launch, if online, quietly checks GitHub Releases once for a newer APK version and prompts the user to download & install if an update exists. Completely silent when offline; no background polling, no saved state.
- **Language discipline:** Keep logic in **one primary programming language (Kotlin)** plus standard Web UI (**HTML + CSS**).
- **Lightweight priority:** Avoid bloated dependencies and unnecessary complexity, especially in the Android APK.

### 2.7 Tests & Maintainability
- Keep automated tests covering core Base features and the 100% zero-storage guarantee.
- Keep the codebase clean, understandable, and maintainable — avoid over-engineering.

---

## 3. Personal Bug Bar (Rules for AI Reviews & Fixes)

To prevent endless "bug-hunting loops," every AI assistant working on this repo must strictly follow this bar:

### What COUNTS as a real bug (Fix these)
1. The app crashes, freezes, or fails to open on the owner's phone or browser.
2. Any **Permanent Base** feature stops working or behaves wrong during normal reading.
3. Any violation of the **100% Zero Storage** rule (writing anything to storage, cookies, cache of user text, or history).
4. Real security flaws when opening pasted/uploaded articles (e.g., script execution / XSS).
5. Broken builds or failing automated tests.

### What DOES NOT count as a bug (Do NOT flag or chase these)
1. Microscopic, 1-in-a-million parser or spec edge cases that never affect normal reading of AI responses, LessWrong, tech blogs, or uploaded files.
2. Enterprise or public-product concerns (multi-user scaling, server/API hardening, SEO, analytics, support for ancient browsers).
3. Unrequested code-style nitpicks, refactors, or rewrites of features that already work.
4. Undoing deliberate choices documented in this file.

### Mandatory Review Rule
- When asked to review the repo, **if there are no real bugs that meet the bar above, say "No real issues found."** Do not invent minor issues just to have something to report.
- Never modify working features outside the user's current request.

---

## 4. Environment & Tooling Check

Before running builds, tests, or setup commands, check both what relevant tools are already available (e.g., Chromium/browser for browser or E2E tests, Android SDK / APK build tools, JDK, Node/Yarn) **and** the environment's resources (mobile/personal device vs. full-resource desktop/server environment, available RAM, and free disk space).

- **Resource-limited or mobile environments:**
  - **Do NOT** download or install heavy tools or large packages (such as Chromium, Android SDK, emulators, or large runtimes).
  - Small, lightweight packages or dependencies may be installed if needed.
  - Run only the builds/tests supported by the tools already present, and clearly report what was skipped.
- **Full-resource environments** (standard desktop/server/sandbox with ample RAM and free disk space):
  - Install any missing tools or packages needed (including browser/E2E or Android APK build tooling) so the full build and test suite can run cleanly.
