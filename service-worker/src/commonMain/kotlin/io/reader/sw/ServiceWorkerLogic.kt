package io.reader.sw

data class SwRequestInfo(
    val url: String,
    val method: String = "GET",
    val mode: String = "same-origin",
    val cache: String? = null,
    val credentials: String? = null
)

interface SwResponseHandle {
    val ok: Boolean
    val status: Int
    fun cloneResponse(): SwResponseHandle
}

interface SwCacheHandle {
    fun match(url: String, onDone: (SwResponseHandle?) -> Unit)
    fun put(url: String, response: SwResponseHandle, onDone: () -> Unit)
    fun addAll(requests: List<SwRequestInfo>, onDone: () -> Unit, onError: (Throwable) -> Unit)
}

interface SwEnvironment {
    val origin: String
    val scope: String
    fun resolveUrl(relativePath: String, base: String): String
    fun stripHash(url: String): String
    fun stripHashAndSearch(url: String): String
    fun extractOrigin(url: String): String
    fun openCache(name: String, onDone: (SwCacheHandle) -> Unit, onError: (Throwable) -> Unit)
    fun cacheKeys(onDone: (List<String>) -> Unit, onError: (Throwable) -> Unit)
    fun deleteCache(name: String, onDone: (Boolean) -> Unit, onError: (Throwable) -> Unit)
    fun fetchNetwork(
        request: SwRequestInfo,
        cacheOption: String?,
        credentialsOption: String?,
        onDone: (SwResponseHandle?) -> Unit,
        onError: (Throwable) -> Unit
    )
    fun errorResponse(): SwResponseHandle
    fun skipWaiting(onDone: () -> Unit, onError: (Throwable) -> Unit)
    fun claimClients(onDone: () -> Unit, onError: (Throwable) -> Unit)
    fun warn(message: String, error: Throwable?)
}

enum class FetchStrategy {
    PASSTHROUGH,
    NAVIGATION,
    APP_SHELL
}

class ServiceWorkerLogic(private val env: SwEnvironment) {
    val rootUrl: String = env.resolveUrl("./", env.scope)
    val indexUrl: String = env.resolveUrl("./index.html", env.scope)
    val appShellUrls: Set<String> = ServiceWorkerConfig.APP_SHELL.map { env.resolveUrl(it, env.scope) }.toSet()
    val canonicalNavigationUrls: Set<String> = setOf(rootUrl, indexUrl)

    fun getRequestUrl(request: SwRequestInfo): String {
        val withoutSearch = env.stripHashAndSearch(request.url)
        if (withoutSearch == rootUrl) return rootUrl
        if (withoutSearch == indexUrl) return indexUrl
        return env.stripHash(request.url)
    }

    fun isSameOriginGet(request: SwRequestInfo): Boolean =
        request.method == "GET" && env.extractOrigin(request.url) == env.origin

    fun isCanonicalAppShellRequest(request: SwRequestInfo): Boolean =
        isSameOriginGet(request) && getRequestUrl(request) in appShellUrls

    fun isCanonicalNavigation(request: SwRequestInfo): Boolean =
        isSameOriginGet(request) && request.mode == "navigate" && getRequestUrl(request) in canonicalNavigationUrls

    fun classifyFetch(request: SwRequestInfo): FetchStrategy {
        if (request.mode == "navigate") {
            return if (isSameOriginGet(request) && request.url.startsWith(env.scope)) {
                FetchStrategy.NAVIGATION
            } else {
                FetchStrategy.PASSTHROUGH
            }
        }
        return if (isCanonicalAppShellRequest(request)) FetchStrategy.APP_SHELL else FetchStrategy.PASSTHROUGH
    }

    fun handleInstall(onDone: () -> Unit, onError: (Throwable) -> Unit) {
        env.openCache(
            name = ServiceWorkerConfig.CACHE_NAME,
            onDone = { cache ->
                val requests = ServiceWorkerConfig.APP_SHELL.map { path ->
                    SwRequestInfo(url = env.resolveUrl(path, env.scope), cache = "reload")
                }
                cache.addAll(
                    requests = requests,
                    onDone = { env.skipWaiting(onDone = onDone, onError = onError) },
                    onError = onError
                )
            },
            onError = onError
        )
    }

    fun handleActivate(onDone: () -> Unit) {
        fun finishActivate() {
            env.claimClients(
                onDone = onDone,
                onError = { err ->
                    env.warn("Service worker clients.claim failed.", err)
                    onDone()
                }
            )
        }
        env.cacheKeys(
            onDone = { keys ->
                val stale = keys.filter {
                    it.startsWith(ServiceWorkerConfig.CACHE_PREFIX) && it != ServiceWorkerConfig.CACHE_NAME
                }
                if (stale.isEmpty()) {
                    finishActivate()
                    return@cacheKeys
                }
                var remaining = stale.size
                fun onDeletedOne() {
                    remaining -= 1
                    if (remaining == 0) {
                        finishActivate()
                    }
                }
                for (key in stale) {
                    env.deleteCache(
                        name = key,
                        onDone = { onDeletedOne() },
                        onError = { err ->
                            env.warn("Service worker stale cache delete failed for $key.", err)
                            onDeletedOne()
                        }
                    )
                }
            },
            onError = { err ->
                env.warn("Service worker caches.keys failed during activate.", err)
                finishActivate()
            }
        )
    }

    private fun safeCachePut(cache: SwCacheHandle, key: String, response: SwResponseHandle, onDone: () -> Unit) {
        try {
            cache.put(key, response) { onDone() }
        } catch (err: Throwable) {
            env.warn("Service worker cache write failed.", err)
            onDone()
        }
    }

    private fun cacheCanonicalNavigation(
        cache: SwCacheHandle,
        request: SwRequestInfo,
        response: SwResponseHandle,
        onDone: () -> Unit
    ) {
        if (!response.ok || !isCanonicalNavigation(request)) {
            onDone()
            return
        }
        val requestUrl = getRequestUrl(request)
        val keys = ArrayList<String>(2)
        keys.add(requestUrl)
        if (requestUrl == rootUrl) keys.add(indexUrl)
        else if (requestUrl == indexUrl) keys.add(rootUrl)

        val clones = try {
            keys.map { response.cloneResponse() }
        } catch (err: Throwable) {
            env.warn("Service worker response clone failed during navigation caching.", err)
            onDone()
            return
        }

        var remaining = keys.size
        for (idx in keys.indices) {
            safeCachePut(cache, keys[idx], clones[idx]) {
                remaining -= 1
                if (remaining == 0) onDone()
            }
        }
    }

    private fun fetchCanonicalNavigationFromNetwork(
        cache: SwCacheHandle?,
        request: SwRequestInfo,
        requestUrl: String,
        onResult: (SwResponseHandle) -> Unit
    ) {
        val fetchReq = SwRequestInfo(
            url = requestUrl,
            method = "GET",
            mode = request.mode,
            cache = "no-cache",
            credentials = "same-origin"
        )
        env.fetchNetwork(
            request = fetchReq,
            cacheOption = "no-cache",
            credentialsOption = "same-origin",
            onDone = { resp ->
                if (cache != null && resp != null && resp.ok) {
                    cacheCanonicalNavigation(cache, request, resp) {
                        onResult(resp)
                    }
                } else {
                    onResult(resp ?: env.errorResponse())
                }
            },
            onError = { onResult(env.errorResponse()) }
        )
    }

    fun handleNavigation(request: SwRequestInfo, onResult: (SwResponseHandle) -> Unit) {
        if (!isCanonicalNavigation(request)) {
            env.fetchNetwork(
                request = request,
                cacheOption = null,
                credentialsOption = null,
                onDone = { resp -> onResult(resp ?: env.errorResponse()) },
                onError = { onResult(env.errorResponse()) }
            )
            return
        }

        val requestUrl = getRequestUrl(request)
        env.openCache(
            name = ServiceWorkerConfig.CACHE_NAME,
            onDone = { cache ->
                cache.match(requestUrl) { matchReq ->
                    if (matchReq != null) {
                        onResult(matchReq)
                        return@match
                    }
                    val fallbackUrl = if (requestUrl == rootUrl) indexUrl else rootUrl
                    cache.match(fallbackUrl) { matchFallback ->
                        if (matchFallback != null) {
                            onResult(matchFallback)
                            return@match
                        }
                        fetchCanonicalNavigationFromNetwork(cache, request, requestUrl, onResult)
                    }
                }
            },
            onError = { err ->
                env.warn("Service worker cache open failed during navigation.", err)
                fetchCanonicalNavigationFromNetwork(null, request, requestUrl, onResult)
            }
        )
    }

    private fun fetchAppShellFromNetwork(
        cache: SwCacheHandle?,
        cacheKey: String,
        request: SwRequestInfo,
        onResult: (SwResponseHandle) -> Unit
    ) {
        env.fetchNetwork(
            request = request,
            cacheOption = "no-cache",
            credentialsOption = null,
            onDone = { resp ->
                if (cache != null && resp != null && resp.ok) {
                    val cloned = try {
                        resp.cloneResponse()
                    } catch (err: Throwable) {
                        env.warn("Service worker response clone failed during app-shell caching.", err)
                        onResult(resp)
                        return@fetchNetwork
                    }
                    safeCachePut(cache, cacheKey, cloned) {
                        onResult(resp)
                    }
                } else {
                    onResult(resp ?: env.errorResponse())
                }
            },
            onError = { onResult(env.errorResponse()) }
        )
    }

    fun handleAppShell(request: SwRequestInfo, onResult: (SwResponseHandle) -> Unit) {
        val cacheKey = getRequestUrl(request)
        env.openCache(
            name = ServiceWorkerConfig.CACHE_NAME,
            onDone = { cache ->
                cache.match(cacheKey) { cached ->
                    if (cached != null) {
                        onResult(cached)
                        return@match
                    }
                    fetchAppShellFromNetwork(cache, cacheKey, request, onResult)
                }
            },
            onError = { err ->
                env.warn("Service worker cache open failed during app-shell fetch.", err)
                fetchAppShellFromNetwork(null, cacheKey, request, onResult)
            }
        )
    }
}
