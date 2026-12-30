'use strict';

const CACHE_NAME = 'reader-webapp-shell';
const CACHE_PREFIX = 'reader-webapp-';
const APP_SHELL = [
  './',
  './index.html',
  './script.js',
  './manifest.webmanifest',
  './vendor/marked.esm.mjs',
  './styles/main.css',
  './styles/themes.css',
  './styles/base.css',
  './styles/landing.css',
  './styles/reader.css',
  './styles/settings.css',
  './styles/audio.css',
  './src/app.mjs',
  './src/core/dom.mjs',
  './src/core/state.mjs',
  './src/core/storage.mjs',
  './src/core/ui.mjs',
  './src/core/utils.mjs',
  './src/parser/html-import.mjs',
  './src/parser/markdown.mjs',
  './src/parser/text-decode.mjs',
  './src/pwa/index.mjs',
  './src/pwa/install-update.mjs',
  './src/pwa/share-and-files.mjs',
  './src/reader/index.mjs',
  './src/reader/navigation.mjs',
  './src/reader/renderer.mjs',
  './src/settings/drawer.mjs',
  './src/settings/index.mjs',
  './src/settings/typography.mjs',
  './src/themes/carousel.mjs',
  './src/themes/presets.mjs',
  './src/themes/theme-applier.mjs',
  './src/tts/bar.mjs',
  './src/tts/core.mjs',
  './src/tts/engine.mjs',
  './src/tts/index.mjs',
  './icons/icon-192.png',
  './icons/icon-512.png',
  './icons/maskable-192.png',
  './icons/maskable-512.png'
];

const ROOT_URL = new URL('./', self.registration.scope).href;
const INDEX_URL = new URL('./index.html', self.registration.scope).href;
const ROOT_URL_WITHOUT_TRAILING_SLASH = ROOT_URL.endsWith('/') ? ROOT_URL.slice(0, -1) : ROOT_URL;
const APP_SHELL_URLS = new Set(APP_SHELL.map(path => new URL(path, self.registration.scope).href));
const CANONICAL_NAVIGATION_URLS = new Set([ROOT_URL, INDEX_URL]);
const SHARE_QUERY_KEYS = ['share_title', 'share_text', 'share_url'];

function hasShareQueryParams(request) {
  const url = new URL(request.url);
  return SHARE_QUERY_KEYS.some(key => url.searchParams.has(key));
}

function getRequestUrl(request) {
  const url = new URL(request.url);
  url.hash = '';
  const withoutSearch = new URL(url.href);
  withoutSearch.search = '';
  if (withoutSearch.href === ROOT_URL_WITHOUT_TRAILING_SLASH || withoutSearch.href === ROOT_URL) {
    return ROOT_URL;
  }
  if (withoutSearch.href === INDEX_URL) {
    return INDEX_URL;
  }
  return url.href;
}

function isSameOriginGet(request) {
  return request.method === 'GET' && new URL(request.url).origin === self.location.origin;
}

function isCanonicalAppShellRequest(request) {
  return isSameOriginGet(request) && APP_SHELL_URLS.has(getRequestUrl(request));
}

function isCanonicalNavigation(request) {
  return request.mode === 'navigate' && CANONICAL_NAVIGATION_URLS.has(getRequestUrl(request));
}

function safeCachePut(cache, request, response) {
  try {
    return cache.put(request, response).catch(err => {
      console.warn('Service worker cache write failed.', err);
    });
  } catch (err) {
    console.warn('Service worker cache write failed.', err);
    return Promise.resolve();
  }
}

async function cacheCanonicalNavigation(cache, request, response) {
  if (!response || !response.ok || !isCanonicalNavigation(request)) return;

  const requestUrl = getRequestUrl(request);
  const cacheWrites = [safeCachePut(cache, requestUrl, response.clone())];

  if (requestUrl === ROOT_URL) {
    cacheWrites.push(safeCachePut(cache, INDEX_URL, response.clone()));
  } else if (requestUrl === INDEX_URL) {
    cacheWrites.push(safeCachePut(cache, ROOT_URL, response.clone()));
  }

  await Promise.all(cacheWrites);
}

async function navigationResponse(request) {
  const url = new URL(request.url);
  if (url.origin !== self.location.origin || !url.href.startsWith(self.registration.scope)) {
    return fetch(request);
  }

  const canonicalNavigation = isCanonicalNavigation(request);
  const cache = await caches.open(CACHE_NAME);

  if (canonicalNavigation && hasShareQueryParams(request)) {
    const cachedShell = await cache.match(INDEX_URL) || await cache.match(ROOT_URL);
    if (cachedShell) return cachedShell;

    try {
      const sanitizedRequest = new Request(getRequestUrl(request), { cache: 'no-cache' });
      const response = await fetch(sanitizedRequest);
      if (response && response.ok) {
        await cacheCanonicalNavigation(cache, request, response);
        return response;
      }
      return response || Response.error();
    } catch (_err) {
      return Response.error();
    }
  }

  try {
    const response = await fetch(request, { cache: 'no-cache' });
    if (response && response.ok) {
      await cacheCanonicalNavigation(cache, request, response);
      return response;
    }

    if (!canonicalNavigation) return response || Response.error();
    const cachedShell = await cache.match(INDEX_URL) || await cache.match(ROOT_URL);
    return cachedShell || response || Response.error();
  } catch (_err) {
    if (!canonicalNavigation) return Response.error();
    const cachedShell = await cache.match(INDEX_URL) || await cache.match(ROOT_URL);
    return cachedShell || Response.error();
  }
}

async function networkFirstAsset(request) {
  const cache = await caches.open(CACHE_NAME);
  try {
    const response = await fetch(request, { cache: 'no-cache' });
    if (response && response.ok) {
      await safeCachePut(cache, request, response.clone());
      return response;
    }
    const cached = await cache.match(request);
    return cached || response || Response.error();
  } catch (_err) {
    const cached = await cache.match(request);
    return cached || Response.error();
  }
}

self.addEventListener('install', event => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE_NAME);
    const requests = APP_SHELL.map(path => new Request(new URL(path, self.registration.scope), { cache: 'reload' }));
    await cache.addAll(requests);
  })());
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys
      .filter(key => key.startsWith(CACHE_PREFIX) && key !== CACHE_NAME)
      .map(key => caches.delete(key)));
    const cache = await caches.open(CACHE_NAME);
    const cachedRequests = await cache.keys();
    await Promise.all(cachedRequests
      .filter(req => !APP_SHELL_URLS.has(getRequestUrl(req)))
      .map(req => cache.delete(req)));
    await self.clients.claim();
  })());
});

self.addEventListener('message', event => {
  if (event && event.data && event.data.type === 'SKIP_WAITING') {
    self.skipWaiting();
  }
});

self.addEventListener('fetch', event => {
  const { request } = event;

  if (request.mode === 'navigate') {
    const url = new URL(request.url);
    if (url.origin === self.location.origin && url.href.startsWith(self.registration.scope)) {
      event.respondWith(navigationResponse(request));
    }
    return;
  }

  if (isCanonicalAppShellRequest(request)) {
    event.respondWith(networkFirstAsset(request));
  }
});
