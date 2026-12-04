package io.reader.sw

import org.w3c.dom.url.URL
import org.w3c.fetch.NO_CACHE
import org.w3c.fetch.RELOAD
import org.w3c.fetch.Request
import org.w3c.fetch.RequestCache
import org.w3c.fetch.RequestCredentials
import org.w3c.fetch.RequestInit
import org.w3c.fetch.Response
import org.w3c.fetch.SAME_ORIGIN
import org.w3c.workers.Cache
import org.w3c.workers.ExtendableEvent
import org.w3c.workers.FetchEvent
import org.w3c.workers.ServiceWorkerGlobalScope
import kotlin.js.Promise

private external val self: ServiceWorkerGlobalScope

private class BrowserResponseHandle(val raw: Response) : SwResponseHandle {
    override val ok: Boolean get() = raw.ok
    override val status: Int get() = raw.status.toInt()
    override fun cloneResponse(): SwResponseHandle = BrowserResponseHandle(raw.clone())
}

private fun toRequestCache(value: String?): RequestCache? = when (value) {
    "reload" -> RequestCache.RELOAD
    "no-cache" -> RequestCache.NO_CACHE
    else -> null
}

private fun toRequestCredentials(value: String?): RequestCredentials? = when (value) {
    "same-origin" -> RequestCredentials.SAME_ORIGIN
    else -> null
}

private fun buildRequestInit(cacheOption: String?, credentialsOption: String?): RequestInit {
    val init: dynamic = js("({})")
    toRequestCache(cacheOption)?.let { init.cache = it }
    toRequestCredentials(credentialsOption)?.let { init.credentials = it }
    return init.unsafeCast<RequestInit>()
}

private class BrowserCacheHandle(private val cache: Cache) : SwCacheHandle {
    override fun match(url: String, onDone: (SwResponseHandle?) -> Unit) {
        try {
            cache.match(url).then(
                onFulfilled = { res ->
                    val matched = res as? Response
                    onDone(if (matched != null) BrowserResponseHandle(matched) else null)
                },
                onRejected = { onDone(null) }
            )
        } catch (_: Throwable) {
            onDone(null)
        }
    }

    override fun put(url: String, response: SwResponseHandle, onDone: () -> Unit) {
        val raw = (response as BrowserResponseHandle).raw
        try {
            cache.put(url, raw).then(
                onFulfilled = { onDone() },
                onRejected = { err ->
                    console.warn("Service worker cache write failed.", err)
                    onDone()
                }
            )
        } catch (err: Throwable) {
            console.warn("Service worker cache write failed.", err)
            onDone()
        }
    }

    override fun addAll(requests: List<SwRequestInfo>, onDone: () -> Unit, onError: (Throwable) -> Unit) {
        try {
            val jsRequests = requests.map { req ->
                Request(req.url, buildRequestInit(req.cache, req.credentials))
            }.toTypedArray()
            cache.addAll(jsRequests).then(
                onFulfilled = { onDone() },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }
}

private class BrowserSwEnvironment(private val scopeGlobal: ServiceWorkerGlobalScope) : SwEnvironment {
    override val origin: String get() = scopeGlobal.location.origin
    override val scope: String get() = scopeGlobal.registration.scope

    override fun resolveUrl(relativePath: String, base: String): String = URL(relativePath, base).href

    override fun stripHash(url: String): String {
        val u = URL(url)
        u.hash = ""
        return u.href
    }

    override fun stripHashAndSearch(url: String): String {
        val u = URL(url)
        u.hash = ""
        u.search = ""
        return u.href
    }

    override fun extractOrigin(url: String): String = URL(url).origin

    override fun openCache(name: String, onDone: (SwCacheHandle) -> Unit, onError: (Throwable) -> Unit) {
        try {
            scopeGlobal.caches.open(name).then(
                onFulfilled = { cache -> onDone(BrowserCacheHandle(cache)) },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }

    override fun cacheKeys(onDone: (List<String>) -> Unit, onError: (Throwable) -> Unit) {
        try {
            scopeGlobal.caches.keys().then(
                onFulfilled = { keys -> onDone(keys.toList()) },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }

    override fun deleteCache(name: String, onDone: (Boolean) -> Unit, onError: (Throwable) -> Unit) {
        try {
            scopeGlobal.caches.delete(name).then(
                onFulfilled = { deleted -> onDone(deleted) },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }

    override fun fetchNetwork(
        request: SwRequestInfo,
        cacheOption: String?,
        credentialsOption: String?,
        onDone: (SwResponseHandle?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        try {
            val reqObj = Request(request.url, buildRequestInit(cacheOption, credentialsOption))
            scopeGlobal.fetch(reqObj).then(
                onFulfilled = { response -> onDone(BrowserResponseHandle(response)) },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }

    override fun errorResponse(): SwResponseHandle = BrowserResponseHandle(Response.error())

    override fun skipWaiting(onDone: () -> Unit, onError: (Throwable) -> Unit) {
        try {
            scopeGlobal.skipWaiting().then(
                onFulfilled = { onDone() },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }

    override fun claimClients(onDone: () -> Unit, onError: (Throwable) -> Unit) {
        try {
            scopeGlobal.clients.claim().then(
                onFulfilled = { onDone() },
                onRejected = { err -> onError(err) }
            )
        } catch (err: Throwable) {
            onError(err)
        }
    }

    override fun warn(message: String, error: Throwable?) {
        console.warn(message, error)
    }
}

private fun isServiceWorkerRuntime(): Boolean {
    return js("typeof self !== 'undefined' && typeof self.registration !== 'undefined' && typeof self.skipWaiting === 'function'") as Boolean
}

fun main() {
    // Skip binding when loaded inside Karma browser test runner (no ServiceWorkerGlobalScope).
    if (!isServiceWorkerRuntime()) return

    val env = BrowserSwEnvironment(self)
    val logic = ServiceWorkerLogic(env)

    self.addEventListener("install", { event ->
        val extendable = event as ExtendableEvent
        extendable.waitUntil(
            Promise<Unit> { resolve, reject ->
                logic.handleInstall(
                    onDone = { resolve(Unit) },
                    onError = { err -> reject(err) }
                )
            }
        )
    })

    self.addEventListener("activate", { event ->
        val extendable = event as ExtendableEvent
        extendable.waitUntil(
            Promise<Unit> { resolve, _ ->
                logic.handleActivate { resolve(Unit) }
            }
        )
    })

    self.addEventListener("fetch", { event ->
        val fetchEvent = event as FetchEvent
        val req = fetchEvent.request
        val info = SwRequestInfo(
            url = req.url,
            method = req.method,
            mode = req.mode.toString()
        )
        when (logic.classifyFetch(info)) {
            FetchStrategy.NAVIGATION -> {
                fetchEvent.respondWith(
                    Promise<Response> { resolve, _ ->
                        try {
                            logic.handleNavigation(info) { resp ->
                                resolve((resp as BrowserResponseHandle).raw)
                            }
                        } catch (_: Throwable) {
                            resolve(Response.error())
                        }
                    }
                )
            }
            FetchStrategy.APP_SHELL -> {
                fetchEvent.respondWith(
                    Promise<Response> { resolve, _ ->
                        try {
                            logic.handleAppShell(info) { resp ->
                                resolve((resp as BrowserResponseHandle).raw)
                            }
                        } catch (_: Throwable) {
                            resolve(Response.error())
                        }
                    }
                )
            }
            FetchStrategy.PASSTHROUGH -> Unit
        }
    })
}
