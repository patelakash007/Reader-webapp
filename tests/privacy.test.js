'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

function walkFiles(dir, ext) {
  const out = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walkFiles(full, ext));
    else if (entry.name.endsWith(ext)) out.push(full);
  }
  return out.sort();
}

(async () => {
  const rootDir = path.resolve(__dirname, '..');
  const { cleanupLegacyBrowserStorage } = await import('../src/core/storage.mjs');

  // 1. Strict CSP, zero third-party URLs, zero browser storage writes across every app file
  const indexHtml = fs.readFileSync(path.join(rootDir, 'index.html'), 'utf8');
  const scriptJs = fs.readFileSync(path.join(rootDir, 'script.js'), 'utf8');
  const swJs = fs.readFileSync(path.join(rootDir, 'sw.js'), 'utf8');
  const manifest = fs.readFileSync(path.join(rootDir, 'manifest.webmanifest'), 'utf8');
  const cssFiles = walkFiles(path.join(rootDir, 'styles'), '.css');
  const srcFiles = walkFiles(path.join(rootDir, 'src'), '.mjs');

  assert(indexHtml.includes('Content-Security-Policy'), 'index.html must include Content-Security-Policy');
  assert(indexHtml.includes("default-src 'self'"), 'CSP must restrict default-src to self');

  // Strip benign XML namespace URLs (e.g., http://www.w3.org/2000/svg) before checking for external URLs
  const hasExternalUrl = text => /https?:\/\/(?!www\.w3\.org\/)/i.test(text);

  for (const [label, content] of [
    ['index.html', indexHtml],
    ['script.js', scriptJs],
    ['sw.js', swJs],
    ['manifest.webmanifest', manifest],
    ...cssFiles.map(f => [path.relative(rootDir, f), fs.readFileSync(f, 'utf8')]),
    ...srcFiles.map(f => [path.relative(rootDir, f), fs.readFileSync(f, 'utf8')])
  ]) {
    assert(!hasExternalUrl(content), `${label} must not reference external third-party URLs`);
    assert(!/cdn(js)?|unpkg|jsdelivr/i.test(content), `${label} must not reference external CDNs`);
  }

  for (const filePath of srcFiles) {
    const rel = path.relative(rootDir, filePath);
    const content = fs.readFileSync(filePath, 'utf8');
    assert(!/indexedDB|document\.cookie/i.test(content), `${rel} must not use IndexedDB or cookies`);
    if (rel !== path.join('src', 'core', 'storage.mjs')) {
      assert(!/localStorage|sessionStorage/.test(content), `${rel} must not access browser storage`);
    }
  }
  console.log(`✓ Zero storage, zero external URLs, and strict CSP verified across ${srcFiles.length} JS + ${cssFiles.length} CSS files.`);

  // 2. Legacy browser storage cleanup removes only known reader_* keys and preserves unrelated keys
  const originalWindow = Object.getOwnPropertyDescriptor(globalThis, 'window');
  const createStorage = initialEntries => {
    const entries = new Map(Object.entries(initialEntries));
    return {
      get length() { return entries.size; },
      key(index) { return Array.from(entries.keys())[index] ?? null; },
      getItem(key) { return entries.has(key) ? entries.get(key) : null; },
      setItem(key, value) { entries.set(String(key), String(value)); },
      removeItem(key) { entries.delete(key); }
    };
  };
  const setWindow = value => Object.defineProperty(globalThis, 'window', {
    configurable: true, enumerable: true, writable: true, value
  });

  try {
    const localStorage = createStorage({
      reader_text: 'old reader content',
      reader_theme: 'old theme',
      reader_custom_feature: 'belongs to another app',
      'reader:other-app': 'belongs to another app',
      unrelated: 'keep me'
    });
    const sessionStorage = createStorage({
      reader_voice_rate: 'old rate',
      session_unrelated: 'keep me'
    });

    setWindow({ localStorage, sessionStorage });
    cleanupLegacyBrowserStorage();

    assert.equal(localStorage.getItem('reader_text'), null);
    assert.equal(localStorage.getItem('reader_theme'), null);
    assert.equal(sessionStorage.getItem('reader_voice_rate'), null);
    assert.equal(localStorage.getItem('reader_custom_feature'), 'belongs to another app');
    assert.equal(localStorage.getItem('reader:other-app'), 'belongs to another app');
    assert.equal(localStorage.getItem('unrelated'), 'keep me');
    assert.equal(sessionStorage.getItem('session_unrelated'), 'keep me');

    const accessibleSessionStorage = createStorage({ reader_text: 'legacy', session_unrelated: 'keep' });
    const restrictedWindow = {};
    Object.defineProperty(restrictedWindow, 'localStorage', {
      configurable: true,
      get() { throw new Error('blocked'); }
    });
    Object.defineProperty(restrictedWindow, 'sessionStorage', {
      configurable: true,
      get() { return accessibleSessionStorage; }
    });
    setWindow(restrictedWindow);
    cleanupLegacyBrowserStorage();
    assert.equal(accessibleSessionStorage.getItem('reader_text'), null);
    assert.equal(accessibleSessionStorage.getItem('session_unrelated'), 'keep');
  } finally {
    if (originalWindow) Object.defineProperty(globalThis, 'window', originalWindow);
    else delete globalThis.window;
  }

  console.log('✓ Legacy browser storage cleanup and isolation passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
