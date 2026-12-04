package io.reader.e2e.harness

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ephemeral local HTTP server mounting a static PWA distribution simultaneously at
 * root (`/`) and GitHub Pages subpath (`/Reader-webapp/`).
 *
 * Enforces strict RFC 3986 percent-decoding (`400`), strict path-traversal and symlink
 * containment (`403`), `404` for missing files, `405` for non-GET/HEAD methods,
 * `302` redirect for `/Reader-webapp` -> `/Reader-webapp/`, accurate MIME types,
 * and `Cache-Control: no-store`.
 */
class LocalPwaServer(
    val rootDir: Path,
    requestedPort: Int = 0
) : AutoCloseable {

    enum class Mount(val pathPrefix: String) {
        ROOT("/"),
        SUBPATH(SUBPATH_PREFIX)
    }

    private val canonicalRoot: Path
    private val server: HttpServer
    private val executor: ExecutorService

    val port: Int
    val rootUrl: String
    val subpathUrl: String

    init {
        val normalized = rootDir.toAbsolutePath().normalize()
        require(Files.isDirectory(normalized)) {
            "LocalPwaServer rootDir does not exist or is not a directory: $normalized"
        }
        canonicalRoot = normalized.toRealPath()

        val threadCounter = AtomicInteger(1)
        executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "local-pwa-server-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }

        server = HttpServer.create(InetSocketAddress("127.0.0.1", requestedPort), 0)
        server.executor = executor
        server.createContext("/", this::handleExchange)
        server.start()

        port = server.address.port
        rootUrl = "http://127.0.0.1:$port/"
        subpathUrl = "http://127.0.0.1:$port$SUBPATH_PREFIX"
    }

    fun urlFor(mount: Mount): String = when (mount) {
        Mount.ROOT -> rootUrl
        Mount.SUBPATH -> subpathUrl
    }

    private fun handleExchange(exchange: HttpExchange) {
        try {
            val method = exchange.requestMethod.uppercase()
            if (method != "GET" && method != "HEAD") {
                exchange.responseHeaders.set("Allow", "GET, HEAD")
                sendTextResponse(exchange, method, 405, "Method Not Allowed")
                return
            }

            val rawPath = exchange.requestURI?.rawPath
            if (rawPath.isNullOrEmpty() || !rawPath.startsWith("/")) {
                sendTextResponse(exchange, method, 400, "Bad Request")
                return
            }

            if (rawPath == SUBPATH_BARE) {
                val rawQuery = exchange.requestURI.rawQuery
                val location = if (rawQuery.isNullOrEmpty()) SUBPATH_PREFIX else "$SUBPATH_PREFIX?$rawQuery"
                exchange.responseHeaders.set("Location", location)
                exchange.responseHeaders.set("Cache-Control", "no-store")
                exchange.sendResponseHeaders(302, -1)
                return
            }

            val decodedPath = try {
                decodePercentPathStrict(rawPath)
            } catch (_: IllegalArgumentException) {
                sendTextResponse(exchange, method, 400, "Bad Request")
                return
            }

            if (isForbiddenPath(decodedPath)) {
                sendTextResponse(exchange, method, 403, "Forbidden")
                return
            }

            val relPath = when {
                decodedPath.startsWith(SUBPATH_PREFIX) -> decodedPath.removePrefix(SUBPATH_PREFIX)
                decodedPath.startsWith("/") -> decodedPath.removePrefix("/")
                else -> {
                    sendTextResponse(exchange, method, 400, "Bad Request")
                    return
                }
            }

            val candidate = if (relPath.isEmpty()) {
                canonicalRoot
            } else {
                canonicalRoot.resolve(relPath).normalize()
            }

            if (!candidate.startsWith(canonicalRoot)) {
                sendTextResponse(exchange, method, 403, "Forbidden")
                return
            }

            val target = if (relPath.isEmpty() || relPath.endsWith("/") || Files.isDirectory(candidate)) {
                candidate.resolve("index.html").normalize()
            } else {
                candidate
            }

            if (!target.startsWith(canonicalRoot)) {
                sendTextResponse(exchange, method, 403, "Forbidden")
                return
            }

            if (!Files.exists(target)) {
                sendTextResponse(exchange, method, 404, "Not Found")
                return
            }

            val realTarget = try {
                target.toRealPath()
            } catch (_: IOException) {
                sendTextResponse(exchange, method, 404, "Not Found")
                return
            }

            if (!realTarget.startsWith(canonicalRoot)) {
                sendTextResponse(exchange, method, 403, "Forbidden")
                return
            }

            if (!Files.isRegularFile(realTarget)) {
                sendTextResponse(exchange, method, 404, "Not Found")
                return
            }

            val bytes = Files.readAllBytes(realTarget)
            exchange.responseHeaders.set("Content-Type", contentTypeFor(realTarget))
            exchange.responseHeaders.set("Cache-Control", "no-store")

            if (method == "HEAD") {
                exchange.responseHeaders.set("Content-Length", bytes.size.toString())
                exchange.sendResponseHeaders(200, -1)
            } else {
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { out ->
                    out.write(bytes)
                }
            }
        } catch (_: Exception) {
            runCatching {
                sendTextResponse(exchange, exchange.requestMethod.uppercase(), 500, "Internal Server Error")
            }
        } finally {
            exchange.close()
        }
    }

    private fun isForbiddenPath(decodedPath: String): Boolean {
        if (decodedPath.indexOf('\u0000') >= 0) return true
        if (decodedPath.indexOf('\\') >= 0) return true
        if (decodedPath.split('/').any { it == ".." }) return true
        return false
    }

    private fun sendTextResponse(exchange: HttpExchange, method: String, status: Int, bodyText: String) {
        val bytes = bodyText.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        if (method == "HEAD") {
            exchange.responseHeaders.set("Content-Length", bytes.size.toString())
            exchange.sendResponseHeaders(status, -1)
        } else {
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { out ->
                out.write(bytes)
            }
        }
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        const val SUBPATH_BARE = "/Reader-webapp"
        const val SUBPATH_PREFIX = "/Reader-webapp/"

        fun resolveDistDir(): Path {
            val configured = System.getProperty("distDir")?.trim().takeUnless { it.isNullOrEmpty() }
                ?: System.getenv("DIST_DIR")?.trim().takeUnless { it.isNullOrEmpty() }

            if (configured != null) {
                val explicit = Paths.get(configured).toAbsolutePath().normalize()
                check(Files.isDirectory(explicit)) {
                    "Configured distDir is not an existing directory: $explicit (from '$configured')"
                }
                return explicit
            }

            val candidates = listOf(
                Paths.get("../build/dist/pwa"),
                Paths.get("build/dist/pwa")
            ).map { it.toAbsolutePath().normalize() }

            val withIndex = candidates.firstOrNull { Files.isRegularFile(it.resolve("index.html")) }
            if (withIndex != null) return withIndex

            val existingDir = candidates.firstOrNull { Files.isDirectory(it) }
            if (existingDir != null) return existingDir

            error(
                "Unable to locate PWA distribution directory. Checked: ${candidates.joinToString()}. " +
                    "Run `./gradlew assembleDist` or pass `-DdistDir=<path>`."
            )
        }

        fun startDefault(): LocalPwaServer = LocalPwaServer(resolveDistDir())

        internal fun decodePercentPathStrict(rawPath: String): String {
            if (!rawPath.startsWith("/")) {
                throw IllegalArgumentException("Request path must start with '/': $rawPath")
            }
            val result = StringBuilder(rawPath.length)
            val byteBuffer = ByteArrayOutputStream()
            var i = 0
            while (i < rawPath.length) {
                val ch = rawPath[i]
                if (ch == '%') {
                    byteBuffer.reset()
                    while (i < rawPath.length && rawPath[i] == '%') {
                        if (i + 2 >= rawPath.length) {
                            throw IllegalArgumentException("Incomplete percent-encoding in path: $rawPath")
                        }
                        val hi = hexDigit(rawPath[i + 1])
                        val lo = hexDigit(rawPath[i + 2])
                        if (hi < 0 || lo < 0) {
                            throw IllegalArgumentException("Invalid hex escape in path: $rawPath")
                        }
                        byteBuffer.write((hi shl 4) or lo)
                        i += 3
                    }
                    val decoder = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                    val decoded = try {
                        decoder.decode(ByteBuffer.wrap(byteBuffer.toByteArray())).toString()
                    } catch (e: CharacterCodingException) {
                        throw IllegalArgumentException("Malformed UTF-8 sequence in path: $rawPath", e)
                    }
                    result.append(decoded)
                } else {
                    result.append(ch)
                    i++
                }
            }
            return result.toString()
        }

        private fun hexDigit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        internal fun contentTypeFor(path: Path): String {
            val name = path.fileName.toString().lowercase()
            return when {
                name.endsWith(".html") || name.endsWith(".htm") -> "text/html; charset=utf-8"
                name.endsWith(".css") -> "text/css; charset=utf-8"
                name.endsWith(".js") || name.endsWith(".mjs") -> "text/javascript; charset=utf-8"
                name.endsWith(".json") -> "application/json; charset=utf-8"
                name.endsWith(".webmanifest") -> "application/manifest+json; charset=utf-8"
                name.endsWith(".png") -> "image/png"
                name.endsWith(".svg") -> "image/svg+xml; charset=utf-8"
                else -> "application/octet-stream"
            }
        }
    }
}
