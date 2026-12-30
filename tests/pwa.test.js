'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SW_PATH = path.join(__dirname, '../sw.js');
const SW_SOURCE = fs.readFileSync(SW_PATH, 'utf8');

class FakeResponse {
  constructor(body = '', { ok = true, status = 200 } = {}) {
    this.body = body;
    this.ok = ok;
    this.status = status;
  }
  clone() {
    return new FakeResponse(this.body, { ok: this.ok, status: this.status });
  }
}

class FakeRequest {
  constructor(url, options = {}) {
    this.url = String(url);
    this.method = options.method || 'GET';
    this.mode = options.mode || 'same-origin';
  }
}

class FakeCache {
  constructor() {
    this.entries = new Map();
  }
  key(request) {
    return request.url || String(request);
  }
  async match(request) {
    return this.entries.get(this.key(request));
  }
  async put(request, response) {
    this.entries.set(this.key(request), response);
  }
  async keys() {
    return [...this.entries.keys()].map(url => new FakeRequest(url));
  }
  async delete(request) {
    return this.entries.delete(this.key(request));
  }
  async addAll(requests) {
    for (const request of requests) {
      const response = await globalFetch(request);
      if (!response.ok) throw new Error(`Unable to precache ${request.url}`);
      await this.put(request, response.clone());
    }
  }
}

const cachesByName = new Map();
const eventHandlers = new Map();
const waitUntilPromises = [];
let fetchQueue = [];
let fetchCalls = [];

function globalFetch(request, options) {
  fetchCalls.push({ request, options });
  const next = fetchQueue.shift();
  if (!next) return Promise.reject(new Error('No fetch response queued.'));
  return next instanceof Error ? Promise.reject(next) : Promise.resolve(next);
}

const self = {
  location: { origin: 'https://reader.example.test' },
  registration: { scope: 'https://reader.example.test/' },
  skipWaitingCalls: 0,
  clients: { claimCalls: 0 },
  addEventListener(type, handler) { eventHandlers.set(type, handler); },
  skipWaiting() { this.skipWaitingCalls += 1; return Promise.resolve(); }
};
self.clients.claim = () => { self.clients.claimCalls += 1; return Promise.resolve(); };

const context = vm.createContext({
  self,
  URL,
  Set,
  Promise,
  Request: FakeRequest,
  Response: Object.assign(FakeResponse, { error: () => new FakeResponse('', { ok: false, status: 0 }) }),
  console: { warn() {}, log() {} },
  fetch: globalFetch,
  caches: {
    async open(name) {
      if (!cachesByName.has(name)) cachesByName.set(name, new FakeCache());
      return cachesByName.get(name);
    },
    async keys() { return [...cachesByName.keys()]; },
    async delete(name) { return cachesByName.delete(name); }
  }
});
vm.runInContext(SW_SOURCE, context, { filename: SW_PATH });

function makeEvent({ request } = {}) {
  const responses = [];
  return {
    request,
    responses,
    waitUntil(promise) { waitUntilPromises.push(Promise.resolve(promise)); },
    respondWith(promise) { responses.push(Promise.resolve(promise)); }
  };
}

async function drainWaitUntil() {
  while (waitUntilPromises.length) {
    await Promise.all(waitUntilPromises.splice(0));
  }
}

function queueFetch(...responses) { fetchQueue.push(...responses); }

function resetRuntime() {
  fetchQueue = [];
  fetchCalls = [];
  waitUntilPromises.length = 0;
  cachesByName.clear();
}

async function testInstallAndActivatePlainCache() {
  resetRuntime();
  const appShellCount = (SW_SOURCE.match(/const\s+APP_SHELL\s*=\s*\[([\s\S]*?)\];/)[1].match(/['"][^'"]+['"]/g) || []).length;
  queueFetch(...Array.from({ length: appShellCount }, () => new FakeResponse('asset')));

  eventHandlers.get('install')(makeEvent());
  await drainWaitUntil();

  assert.equal(fetchCalls.length, appShellCount, 'install should precache exact APP_SHELL count');
  assert.equal(self.skipWaitingCalls, 0, 'install should defer skipWaiting until SKIP_WAITING message');
  assert.equal(cachesByName.has('reader-webapp-shell'), true);

  const shellCache = cachesByName.get('reader-webapp-shell');
  await shellCache.put(new FakeRequest('https://reader.example.test/stale-removed-file.js'), new FakeResponse('stale'));
  cachesByName.set('reader-webapp-old-cache', new FakeCache());
  cachesByName.set('unrelated-cache', new FakeCache());
  eventHandlers.get('activate')(makeEvent());
  await drainWaitUntil();

  assert.equal(cachesByName.has('reader-webapp-old-cache'), false);
  assert.equal(cachesByName.has('reader-webapp-shell'), true);
  assert.equal(cachesByName.has('unrelated-cache'), true);
  assert.equal(await shellCache.match('https://reader.example.test/stale-removed-file.js'), undefined, 'activate should prune stale entries from reader-webapp-shell');
  assert.equal(self.clients.claimCalls > 0, true);
}

async function testNetworkFirstUpdatesCacheWhenOnline() {
  resetRuntime();
  const cache = new FakeCache();
  cachesByName.set('reader-webapp-shell', cache);
  const request = new FakeRequest('https://reader.example.test/styles/themes.css');
  await cache.put(request, new FakeResponse('old-css'));
  queueFetch(new FakeResponse('fresh-css'));

  const event = makeEvent({ request });
  eventHandlers.get('fetch')(event);
  const response = await event.responses[0];

  assert.equal(response.body, 'fresh-css');
  assert.equal(fetchCalls[0].options.cache, 'no-cache');
  assert.equal((await cache.match(request)).body, 'fresh-css');
}

async function testAssetFallsBackToCacheWhenOffline() {
  resetRuntime();
  const cache = new FakeCache();
  cachesByName.set('reader-webapp-shell', cache);
  const request = new FakeRequest('https://reader.example.test/vendor/marked.esm.mjs');
  await cache.put(request, new FakeResponse('cached-marked'));
  queueFetch(new Error('offline'));

  const event = makeEvent({ request });
  eventHandlers.get('fetch')(event);
  assert.equal((await event.responses[0]).body, 'cached-marked');
}

async function testCanonicalNavigationAndShareOfflineFallback() {
  resetRuntime();
  const cache = new FakeCache();
  cachesByName.set('reader-webapp-shell', cache);
  await cache.put(new FakeRequest('https://reader.example.test/index.html'), new FakeResponse('cached-shell'));
  queueFetch(new FakeResponse('server-error', { ok: false, status: 503 }));

  const navEvent = makeEvent({ request: new FakeRequest('https://reader.example.test/', { mode: 'navigate' }) });
  eventHandlers.get('fetch')(navEvent);
  assert.equal((await navEvent.responses[0]).body, 'cached-shell');

  fetchCalls.length = 0;
  const shareEvent = makeEvent({ request: new FakeRequest('https://reader.example.test/?share_title=Hello&share_text=PrivateSecret', { mode: 'navigate' }) });
  eventHandlers.get('fetch')(shareEvent);
  assert.equal((await shareEvent.responses[0]).body, 'cached-shell');
  assert.equal(fetchCalls.length, 0, 'share_target navigation must serve cached shell without sending shared text over the network');

  // Even with an empty cache, share_target navigation must strip share query params before fetching
  await cache.delete(new FakeRequest('https://reader.example.test/index.html'));
  queueFetch(new FakeResponse('fresh-shell'));
  const uncachedShareEvent = makeEvent({ request: new FakeRequest('https://reader.example.test/?share_title=Secret&share_text=Body&share_url=https://example.com', { mode: 'navigate' }) });
  eventHandlers.get('fetch')(uncachedShareEvent);
  assert.equal((await uncachedShareEvent.responses[0]).body, 'fresh-shell');
  assert.equal(fetchCalls.length, 1);
  assert.equal(fetchCalls[0].request.url, 'https://reader.example.test/', 'uncached share_target fetch must strip share query params');
}

async function testNonCanonicalNavigationPreservesErrors() {
  resetRuntime();
  const cache = new FakeCache();
  cachesByName.set('reader-webapp-shell', cache);
  await cache.put(new FakeRequest('https://reader.example.test/index.html'), new FakeResponse('cached-shell'));

  const notFound = new FakeResponse('not-found', { ok: false, status: 404 });
  queueFetch(notFound);
  const httpEvent = makeEvent({ request: new FakeRequest('https://reader.example.test/missing', { mode: 'navigate' }) });
  eventHandlers.get('fetch')(httpEvent);
  assert.equal(await httpEvent.responses[0], notFound);

  queueFetch(new Error('offline'));
  const offlineEvent = makeEvent({ request: new FakeRequest('https://reader.example.test/missing', { mode: 'navigate' }) });
  eventHandlers.get('fetch')(offlineEvent);
  assert.equal((await offlineEvent.responses[0]).status, 0);
}

async function testShareLaunchUrlStrippingAndInstallUpdate() {
  resetRuntime();
  const beforeSkip = self.skipWaitingCalls;
  eventHandlers.get('message')({ data: { type: 'SKIP_WAITING' } });
  assert.equal(self.skipWaitingCalls, beforeSkip + 1);

  const { createAppContext } = await import('../src/core/state.mjs');
  const { createPwaController, extractSharedTextFromSearch, isSupportedReaderFile, MAX_RAW_FILE_BYTES, readLocalReaderFile } = await import('../src/pwa/index.mjs');

  // Share launch strips query params from URL (even when share params are blank)
  const originalWindow = global.window;
  try {
    const replacedUrls = [];
    const loadedTexts = [];
    const ctx = createAppContext({ pasteArea: { value: '' }, updateBanner: { hidden: true } });
    const pwa = createPwaController(ctx, {
      ui: { showLoader() {}, hideLoader() {}, showStatus() {} },
      reader: { toggleClearBtn() {}, loadTextFlow: t => loadedTexts.push(t) }
    });

    global.window = {
      location: { href: 'https://reader.example.test/?share_title=Note&share_text=Body&keep=1', search: '?share_title=Note&share_text=Body&keep=1', reload() {} },
      history: { replaceState: (_s, _t, u) => replacedUrls.push(u) }
    };
    assert.equal(pwa.consumeSharedLaunch(), true);
    assert.equal(replacedUrls.at(-1), '/?keep=1', 'Share params must be stripped immediately from URL');
    assert.equal(loadedTexts.at(-1), '# Note\n\nBody');

    global.window = {
      location: { href: 'https://reader.example.test/?share_title=&share_text=%20', search: '?share_title=&share_text=%20', reload() {} },
      history: { replaceState: (_s, _t, u) => replacedUrls.push(u) }
    };
    assert.equal(pwa.consumeSharedLaunch(), false);
    assert.equal(replacedUrls.at(-1), '/', 'Blank share params must also be stripped from URL');

    // Update banner & SKIP_WAITING trigger waits for controllerchange before reloading
    const originalNavigator = Object.getOwnPropertyDescriptor(globalThis, 'navigator');
    let postedMessage = null;
    let reloaded = false;
    let controllerChangeHandler = null;
    global.window.location.reload = () => { reloaded = true; };
    Object.defineProperty(globalThis, 'navigator', {
      configurable: true,
      writable: true,
      value: {
        serviceWorker: {
          addEventListener(type, fn) { if (type === 'controllerchange') controllerChangeHandler = fn; },
          removeEventListener() {}
        }
      }
    });
    try {
      pwa.showUpdateBanner({ postMessage: msg => { postedMessage = msg; } });
      assert.equal(ctx.els.updateBanner.hidden, false);
      pwa.applyPendingUpdate();
      assert.equal(ctx.els.updateBanner.hidden, true);
      assert.deepEqual(postedMessage, { type: 'SKIP_WAITING' });
      assert.equal(reloaded, false, 'applyPendingUpdate must wait for controllerchange before reloading');
      assert.equal(typeof controllerChangeHandler, 'function');
      controllerChangeHandler();
      assert.equal(reloaded, true, 'page must reload once controllerchange fires');
    } finally {
      if (originalNavigator) Object.defineProperty(globalThis, 'navigator', originalNavigator);
      else delete globalThis.navigator;
    }
  } finally {
    global.window = originalWindow;
  }

  assert.equal(extractSharedTextFromSearch(''), null);
  assert.equal(
    extractSharedTextFromSearch('?share_title=Article&share_text=Body+text&share_url=https%3A%2F%2Fexample.com'),
    '# Article\n\nBody text\n\nhttps://example.com'
  );
  assert.equal(isSupportedReaderFile({ name: 'notes.md', type: '' }), true);
  assert.equal(isSupportedReaderFile({ name: 'draft.txt', type: '' }), true);
  assert.equal(isSupportedReaderFile({ name: 'saved.html', type: '' }), true);
  assert.equal(isSupportedReaderFile({ name: 'noext', type: 'text/plain; charset=utf-8' }), true);
  assert.equal(isSupportedReaderFile({ name: 'archive.zip', type: 'application/zip' }), false);

  const mdBytes = new TextEncoder().encode('# Hello\n\nFrom local file.');
  const mdResult = await readLocalReaderFile({
    name: 'readme.md', type: 'text/markdown', size: mdBytes.byteLength,
    async arrayBuffer() { return mdBytes.buffer; }
  });
  assert.equal(mdResult.text, '# Hello\n\nFrom local file.');

  const htmlBytes = new TextEncoder().encode('<html><body><p>Clean read</p><script>evil()</script></body></html>');
  const htmlResult = await readLocalReaderFile({
    name: 'article.htm', type: 'text/html', size: htmlBytes.byteLength,
    async arrayBuffer() { return htmlBytes.buffer; }
  });
  assert.equal(htmlResult.text.includes('Clean read'), true);
  assert.equal(htmlResult.text.includes('evil()'), false);

  await assert.rejects(
    () => readLocalReaderFile({ name: 'big.txt', type: 'text/plain', size: MAX_RAW_FILE_BYTES + 1, async text() { return 'x'; } }),
    /too large/i
  );
  await assert.rejects(
    () => readLocalReaderFile({ name: 'bad.zip', type: 'application/zip', size: 10, async text() { return 'x'; } }),
    /\.md, \.txt, or \.html/i
  );
}

async function run() {
  const tests = [
    ['plain offline cache install/activate', testInstallAndActivatePlainCache],
    ['network-first asset refresh when online', testNetworkFirstUpdatesCacheWhenOnline],
    ['offline asset fallback from cache', testAssetFallsBackToCacheWhenOffline],
    ['canonical and share_target offline navigation fallback', testCanonicalNavigationAndShareOfflineFallback],
    ['non-canonical navigation preserves errors', testNonCanonicalNavigationPreservesErrors],
    ['share URL stripping, update banner, and local file helpers', testShareLaunchUrlStrippingAndInstallUpdate]
  ];

  for (const [name, test] of tests) {
    await test();
    console.log(`✓ ${name}`);
  }
  console.log(`PWA tests passed: ${tests.length}/${tests.length}`);
}

run().catch(error => {
  console.error(error.stack || error);
  process.exit(1);
});
