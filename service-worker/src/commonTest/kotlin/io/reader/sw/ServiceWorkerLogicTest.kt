package io.reader.sw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ServiceWorkerLogicTest {
    private data class FakeResponse(
        val body: String,
        override val ok: Boolean = true,
        override val status: Int = 200
    ) : SwResponseHandle {
        override fun cloneResponse(): SwResponseHandle = copy()
    }

    private data class FetchCall(
        val request: SwRequestInfo,
        val cacheOption: String?,
        val credentialsOption: String?
    )

    private class FakeCache(private val fetchFn: (SwRequestInfo) -> Result<SwResponseHandle>) : SwCacheHandle {
        val entries = LinkedHashMap<String, SwResponseHandle>()

        override fun match(url: String, onDone: (SwResponseHandle?) -> Unit) {
            onDone(entries[url])
        }

        override fun put(url: String, response: SwResponseHandle, onDone: () -> Unit) {
            entries[url] = response
            onDone()
        }

        override fun addAll(requests: List<SwRequestInfo>, onDone: () -> Unit, onError: (Throwable) -> Unit) {
            for (req in requests) {
                val res = fetchFn(req)
                val resp = res.getOrElse {
                    onError(it)
                    return
                }
                if (!resp.ok) {
                    onError(IllegalStateException("Unable to precache ${req.url}"))
                    return
                }
                entries[req.url] = resp.cloneResponse()
            }
            onDone()
        }
    }

    private class FakeSwEnv(
        override val origin: String = "https://reader.example.test",
        override val scope: String = "https://reader.example.test/"
    ) : SwEnvironment {
        val caches = LinkedHashMap<String, FakeCache>()
        val fetchQueue = ArrayDeque<Result<SwResponseHandle>>()
        val fetchCalls = ArrayList<FetchCall>()
        var skipWaitingCalls = 0
        var claimClientsCalls = 0

        fun queueOk(body: String) {
            fetchQueue.addLast(Result.success(FakeResponse(body)))
        }

        fun queueResponse(resp: FakeResponse) {
            fetchQueue.addLast(Result.success(resp))
        }

        fun queueError(msg: String = "offline") {
            fetchQueue.addLast(Result.failure(RuntimeException(msg)))
        }

        override fun resolveUrl(relativePath: String, base: String): String {
            val normalizedBase = if (base.endsWith("/")) base else "$base/"
            val clean = relativePath.removePrefix("./")
            return normalizedBase + clean
        }

        override fun stripHash(url: String): String {
            val idx = url.indexOf('#')
            return if (idx == -1) url else url.substring(0, idx)
        }

        override fun stripHashAndSearch(url: String): String {
            val noHash = stripHash(url)
            val idx = noHash.indexOf('?')
            return if (idx == -1) noHash else noHash.substring(0, idx)
        }

        override fun extractOrigin(url: String): String {
            val schemeEnd = url.indexOf("://")
            if (schemeEnd == -1) return ""
            val slash = url.indexOf('/', schemeEnd + 3)
            return if (slash == -1) url else url.substring(0, slash)
        }

        private fun doFetch(req: SwRequestInfo, cacheOpt: String?, credOpt: String?): Result<SwResponseHandle> {
            fetchCalls.add(FetchCall(req, cacheOpt, credOpt))
            return fetchQueue.removeFirstOrNull() ?: Result.failure(RuntimeException("No fetch response queued"))
        }

        var failOpenCache: Throwable? = null
        var failCacheKeys: Throwable? = null
        var failDeleteCacheKey: String? = null
        var failClaimClients: Throwable? = null
        val warnings = ArrayList<String>()

        override fun openCache(name: String, onDone: (SwCacheHandle) -> Unit, onError: (Throwable) -> Unit) {
            failOpenCache?.let {
                onError(it)
                return
            }
            val cache = caches.getOrPut(name) { FakeCache { req -> doFetch(req, req.cache, req.credentials) } }
            onDone(cache)
        }

        override fun cacheKeys(onDone: (List<String>) -> Unit, onError: (Throwable) -> Unit) {
            failCacheKeys?.let {
                onError(it)
                return
            }
            onDone(caches.keys.toList())
        }

        override fun deleteCache(name: String, onDone: (Boolean) -> Unit, onError: (Throwable) -> Unit) {
            if (failDeleteCacheKey == name) {
                onError(RuntimeException("delete failed"))
                return
            }
            onDone(caches.remove(name) != null)
        }

        override fun fetchNetwork(
            request: SwRequestInfo,
            cacheOption: String?,
            credentialsOption: String?,
            onDone: (SwResponseHandle?) -> Unit,
            onError: (Throwable) -> Unit
        ) {
            val res = doFetch(request, cacheOption, credentialsOption)
            res.fold(
                onSuccess = { onDone(it) },
                onFailure = { onError(it) }
            )
        }

        override fun errorResponse(): SwResponseHandle = FakeResponse("", ok = false, status = 0)

        override fun skipWaiting(onDone: () -> Unit, onError: (Throwable) -> Unit) {
            skipWaitingCalls += 1
            onDone()
        }

        override fun claimClients(onDone: () -> Unit, onError: (Throwable) -> Unit) {
            claimClientsCalls += 1
            failClaimClients?.let {
                onError(it)
                return
            }
            onDone()
        }

        override fun warn(message: String, error: Throwable?) {
            warnings.add(message)
        }
    }

    @Test
    fun installAndActivateVersionedCaches() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)
        repeat(ServiceWorkerConfig.APP_SHELL.size) { env.queueOk("asset") }

        var installed = false
        logic.handleInstall(onDone = { installed = true }, onError = { throw it })
        assertTrue(installed)
        assertEquals(1, env.skipWaitingCalls)
        assertTrue(ServiceWorkerConfig.CACHE_NAME in env.caches)
        assertEquals(ServiceWorkerConfig.APP_SHELL.size, env.caches[ServiceWorkerConfig.CACHE_NAME]!!.entries.size)
        assertTrue(env.fetchCalls.all { it.request.cache == "reload" })

        env.caches["reader-webapp-shell-v19"] = FakeCache { Result.failure(RuntimeException()) }
        env.caches["reader-webapp-shell-v20"] = FakeCache { Result.failure(RuntimeException()) }
        env.caches["unrelated-cache"] = FakeCache { Result.failure(RuntimeException()) }

        var activated = false
        logic.handleActivate { activated = true }
        assertTrue(activated)
        assertFalse("reader-webapp-shell-v19" in env.caches)
        assertFalse("reader-webapp-shell-v20" in env.caches)
        assertTrue(ServiceWorkerConfig.CACHE_NAME in env.caches)
        assertTrue("unrelated-cache" in env.caches)
        assertEquals(1, env.claimClientsCalls)
    }

    @Test
    fun appShellAtomicCacheFirstAndMissFill() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)
        val cache = FakeCache { Result.failure(RuntimeException()) }
        env.caches[ServiceWorkerConfig.CACHE_NAME] = cache
        val styleUrl = "https://reader.example.test/style.css"
        cache.entries[styleUrl] = FakeResponse("cached-style")

        var hitResp: SwResponseHandle? = null
        logic.handleAppShell(SwRequestInfo(styleUrl)) { hitResp = it }
        assertEquals("cached-style", (hitResp as FakeResponse).body)
        assertEquals(0, env.fetchCalls.size)

        val bundleUrl = "https://reader.example.test/reader-webapp.js"
        env.queueOk("fetched-bundle")
        var missResp: SwResponseHandle? = null
        logic.handleAppShell(SwRequestInfo(bundleUrl)) { missResp = it }
        assertEquals("fetched-bundle", (missResp as FakeResponse).body)
        assertEquals(1, env.fetchCalls.size)
        assertEquals("no-cache", env.fetchCalls[0].cacheOption)
        assertEquals("fetched-bundle", (cache.entries[bundleUrl] as FakeResponse).body)
    }

    @Test
    fun canonicalNavigationAtomicCacheFirstAndDualKeyMissMirror() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)
        val cache = FakeCache { Result.failure(RuntimeException()) }
        env.caches[ServiceWorkerConfig.CACHE_NAME] = cache
        cache.entries["https://reader.example.test/index.html"] = FakeResponse("cached-shell")
        env.queueOk("newer-shell")

        var hitResp: SwResponseHandle? = null
        logic.handleNavigation(SwRequestInfo("https://reader.example.test/", mode = "navigate")) { hitResp = it }
        assertEquals("cached-shell", (hitResp as FakeResponse).body)
        assertEquals(0, env.fetchCalls.size)

        val env2 = FakeSwEnv()
        val logic2 = ServiceWorkerLogic(env2)
        env2.queueOk("fetched-shell")
        var missResp: SwResponseHandle? = null
        logic2.handleNavigation(SwRequestInfo("https://reader.example.test/?q=1#sec", mode = "navigate")) { missResp = it }
        assertEquals("fetched-shell", (missResp as FakeResponse).body)
        assertEquals(1, env2.fetchCalls.size)
        assertEquals("no-cache", env2.fetchCalls[0].cacheOption)
        assertEquals("same-origin", env2.fetchCalls[0].credentialsOption)
        val c2 = env2.caches[ServiceWorkerConfig.CACHE_NAME]!!
        assertEquals("fetched-shell", (c2.entries["https://reader.example.test/"] as FakeResponse).body)
        assertEquals("fetched-shell", (c2.entries["https://reader.example.test/index.html"] as FakeResponse).body)
    }

    @Test
    fun nonCanonicalNavigationPreservesHttpErrorsAndOfflineError() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)
        val cache = FakeCache { Result.failure(RuntimeException()) }
        env.caches[ServiceWorkerConfig.CACHE_NAME] = cache
        cache.entries["https://reader.example.test/index.html"] = FakeResponse("cached-shell")

        val notFound = FakeResponse("not-found", ok = false, status = 404)
        env.queueResponse(notFound)
        var resp404: SwResponseHandle? = null
        logic.handleNavigation(SwRequestInfo("https://reader.example.test/missing", mode = "navigate")) { resp404 = it }
        assertEquals(404, resp404!!.status)

        env.queueError("offline")
        var offlineResp: SwResponseHandle? = null
        logic.handleNavigation(SwRequestInfo("https://reader.example.test/missing", mode = "navigate")) { offlineResp = it }
        assertEquals(0, offlineResp!!.status)
    }

    @Test
    fun uncachedOfflineAppShellReturnsStatusZeroAndUnknownAssetPassesThrough() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)
        env.queueError("offline")
        var resp: SwResponseHandle? = null
        logic.handleAppShell(SwRequestInfo("https://reader.example.test/style.css")) { resp = it }
        assertEquals(0, resp!!.status)

        assertEquals(
            FetchStrategy.PASSTHROUGH,
            logic.classifyFetch(SwRequestInfo("https://reader.example.test/unknown.js"))
        )
        assertEquals(
            FetchStrategy.APP_SHELL,
            logic.classifyFetch(SwRequestInfo("https://reader.example.test/reader-webapp.js"))
        )
    }

    @Test
    fun subpathGitHubPagesScopeWorksIdentically() {
        val env = FakeSwEnv(
            origin = "https://patelakash007.github.io",
            scope = "https://patelakash007.github.io/Reader-webapp/"
        )
        val logic = ServiceWorkerLogic(env)
        assertEquals("https://patelakash007.github.io/Reader-webapp/", logic.rootUrl)
        assertEquals("https://patelakash007.github.io/Reader-webapp/index.html", logic.indexUrl)
        assertEquals(
            FetchStrategy.NAVIGATION,
            logic.classifyFetch(SwRequestInfo("https://patelakash007.github.io/Reader-webapp/", mode = "navigate"))
        )
        assertEquals(
            FetchStrategy.APP_SHELL,
            logic.classifyFetch(SwRequestInfo("https://patelakash007.github.io/Reader-webapp/reader-webapp.js"))
        )
        assertEquals(
            FetchStrategy.PASSTHROUGH,
            logic.classifyFetch(SwRequestInfo("https://patelakash007.github.io/other-repo/", mode = "navigate"))
        )
        assertNotNull(ServiceWorkerConfig.APP_SHELL.find { it == "./reader-webapp.js" })
    }

    @Test
    fun cacheStorageFailuresRecoverCleanlyWithoutHanging() {
        // 1. openCache failure during install propagates cleanly to onError
        val installEnv = FakeSwEnv().apply { failOpenCache = RuntimeException("quota exceeded") }
        var installErr: Throwable? = null
        ServiceWorkerLogic(installEnv).handleInstall(onDone = {}, onError = { installErr = it })
        assertNotNull(installErr)

        // 2. cacheKeys / deleteCache / claimClients failures during activate still complete onDone
        val activateEnv = FakeSwEnv().apply {
            caches["reader-webapp-shell-v19"] = FakeCache { Result.failure(RuntimeException()) }
            caches["reader-webapp-shell-v20"] = FakeCache { Result.failure(RuntimeException()) }
            failDeleteCacheKey = "reader-webapp-shell-v19"
            failClaimClients = RuntimeException("claim failed")
        }
        var activated = false
        ServiceWorkerLogic(activateEnv).handleActivate { activated = true }
        assertTrue(activated)
        assertFalse("reader-webapp-shell-v20" in activateEnv.caches)
        assertTrue(activateEnv.warnings.size >= 2)

        // 3. openCache failure during canonical navigation & app-shell fetch falls back to network
        val fetchEnv = FakeSwEnv().apply {
            failOpenCache = RuntimeException("storage unavailable")
            queueOk("network-nav")
            queueOk("network-css")
        }
        val fetchLogic = ServiceWorkerLogic(fetchEnv)
        var navResp: SwResponseHandle? = null
        fetchLogic.handleNavigation(SwRequestInfo("https://reader.example.test/", mode = "navigate")) { navResp = it }
        assertEquals("network-nav", (navResp as FakeResponse).body)

        var cssResp: SwResponseHandle? = null
        fetchLogic.handleAppShell(SwRequestInfo("https://reader.example.test/style.css")) { cssResp = it }
        assertEquals("network-css", (cssResp as FakeResponse).body)
    }

    @Test
    fun nonGetAndCrossOriginRequestsPassThrough() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)

        assertEquals(
            FetchStrategy.PASSTHROUGH,
            logic.classifyFetch(SwRequestInfo("https://reader.example.test/style.css", method = "POST"))
        )
        assertEquals(
            FetchStrategy.PASSTHROUGH,
            logic.classifyFetch(SwRequestInfo("https://reader.example.test/style.css", method = "HEAD"))
        )
        assertEquals(
            FetchStrategy.PASSTHROUGH,
            logic.classifyFetch(SwRequestInfo("https://evil.example/style.css", method = "GET"))
        )
        assertEquals(
            FetchStrategy.PASSTHROUGH,
            logic.classifyFetch(SwRequestInfo("https://evil.example/", method = "GET", mode = "navigate"))
        )
    }

    @Test
    fun indexHtmlQueryMirroringNonOkResponsesNeverPoisonCacheAndInstallFailsCleanly() {
        // Canonical index.html?q=1#frag mirrors to both root and index keys
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)
        env.queueOk("fresh-index")
        var navResp: SwResponseHandle? = null
        logic.handleNavigation(SwRequestInfo("https://reader.example.test/index.html?v=2#top", mode = "navigate")) {
            navResp = it
        }
        assertEquals("fresh-index", (navResp as FakeResponse).body)
        val cache = env.caches[ServiceWorkerConfig.CACHE_NAME]!!
        assertEquals("fresh-index", (cache.entries["https://reader.example.test/"] as FakeResponse).body)
        assertEquals("fresh-index", (cache.entries["https://reader.example.test/index.html"] as FakeResponse).body)

        // Non-ok 500 response on app-shell or canonical navigation miss must NOT poison cache
        val errEnv = FakeSwEnv()
        val errLogic = ServiceWorkerLogic(errEnv)
        errEnv.queueResponse(FakeResponse("server-error", ok = false, status = 500))
        var errShell: SwResponseHandle? = null
        errLogic.handleAppShell(SwRequestInfo("https://reader.example.test/style.css")) { errShell = it }
        assertEquals(500, errShell!!.status)
        assertFalse("https://reader.example.test/style.css" in errEnv.caches[ServiceWorkerConfig.CACHE_NAME]!!.entries)

        errEnv.queueResponse(FakeResponse("bad-gateway", ok = false, status = 502))
        var errNav: SwResponseHandle? = null
        errLogic.handleNavigation(SwRequestInfo("https://reader.example.test/", mode = "navigate")) { errNav = it }
        assertEquals(502, errNav!!.status)
        assertTrue(errEnv.caches[ServiceWorkerConfig.CACHE_NAME]!!.entries.isEmpty())

        // Install aborts without skipWaiting if any precache response is non-ok
        val failInstallEnv = FakeSwEnv()
        failInstallEnv.queueOk("ok-1")
        failInstallEnv.queueResponse(FakeResponse("not-found", ok = false, status = 404))
        var installError: Throwable? = null
        var installDone = false
        ServiceWorkerLogic(failInstallEnv).handleInstall(
            onDone = { installDone = true },
            onError = { installError = it }
        )
        assertFalse(installDone)
        assertNotNull(installError)
        assertEquals(0, failInstallEnv.skipWaitingCalls)

        // Activate with zero stale caches still claims clients cleanly
        val cleanEnv = FakeSwEnv()
        cleanEnv.caches[ServiceWorkerConfig.CACHE_NAME] = FakeCache { Result.failure(RuntimeException()) }
        var cleanActivated = false
        ServiceWorkerLogic(cleanEnv).handleActivate { cleanActivated = true }
        assertTrue(cleanActivated)
        assertEquals(1, cleanEnv.claimClientsCalls)
    }

    @Test
    fun nonGetNavigationPassesThroughAndCloneFailuresDeliverResponseSafely() {
        val env = FakeSwEnv()
        val logic = ServiceWorkerLogic(env)

        val postNav = SwRequestInfo("https://reader.example.test/", method = "POST", mode = "navigate")
        assertFalse(logic.isCanonicalNavigation(postNav))
        assertEquals(FetchStrategy.PASSTHROUGH, logic.classifyFetch(postNav))

        val putSubpathNav = SwRequestInfo("https://reader.example.test/index.html", method = "PUT", mode = "navigate")
        assertFalse(logic.isCanonicalNavigation(putSubpathNav))
        assertEquals(FetchStrategy.PASSTHROUGH, logic.classifyFetch(putSubpathNav))

        val disturbedNavResp = object : SwResponseHandle {
            override val ok: Boolean = true
            override val status: Int = 200
            override fun cloneResponse(): SwResponseHandle {
                throw IllegalStateException("Body already used")
            }
        }
        env.fetchQueue.addLast(Result.success(disturbedNavResp))
        var navResult: SwResponseHandle? = null
        logic.handleNavigation(SwRequestInfo("https://reader.example.test/", mode = "navigate")) {
            navResult = it
        }
        assertEquals(200, navResult?.status)
        assertTrue(env.warnings.isNotEmpty())

        val warnCountBeforeShell = env.warnings.size
        val disturbedShellResp = object : SwResponseHandle {
            override val ok: Boolean = true
            override val status: Int = 200
            override fun cloneResponse(): SwResponseHandle {
                throw IllegalStateException("Body already used")
            }
        }
        env.fetchQueue.addLast(Result.success(disturbedShellResp))
        var shellResult: SwResponseHandle? = null
        logic.handleAppShell(SwRequestInfo("https://reader.example.test/style.css")) {
            shellResult = it
        }
        assertEquals(200, shellResult?.status)
        assertTrue(env.warnings.size > warnCountBeforeShell)
    }

    @Test
    fun contentHashedCacheNameAndNonCanonicalNavigationPassthrough() {
        assertTrue(
            Regex("^reader-webapp-shell-[0-9a-f]{12}$").matches(ServiceWorkerConfig.CACHE_NAME),
            "Expected content-hashed cache name, got ${ServiceWorkerConfig.CACHE_NAME}"
        )

        val rootLogic = ServiceWorkerLogic(FakeSwEnv())
        assertEquals(
            FetchStrategy.PASSTHROUGH,
            rootLogic.classifyFetch(SwRequestInfo("https://reader.example.test/missing-page", mode = "navigate"))
        )
        assertEquals(
            FetchStrategy.NAVIGATION,
            rootLogic.classifyFetch(SwRequestInfo("https://reader.example.test/?q=1#top", mode = "navigate"))
        )

        val subpathLogic = ServiceWorkerLogic(
            FakeSwEnv(
                origin = "https://patelakash007.github.io",
                scope = "https://patelakash007.github.io/Reader-webapp/"
            )
        )
        assertEquals(
            FetchStrategy.PASSTHROUGH,
            subpathLogic.classifyFetch(
                SwRequestInfo("https://patelakash007.github.io/Reader-webapp/missing-page", mode = "navigate")
            )
        )
    }
}
