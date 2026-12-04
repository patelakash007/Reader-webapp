package io.reader.e2e.harness

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

@Tag("harness")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocalPwaServerTest {

    private lateinit var server: LocalPwaServer
    private lateinit var httpClient: HttpClient

    @BeforeAll
    fun setUp() {
        server = LocalPwaServer.startDefault()
        httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
    }

    @AfterAll
    fun tearDown() {
        if (::server.isInitialized) {
            server.close()
        }
    }

    @Test
    fun `root mount serves index html with no-store cache header`() {
        for (path in listOf("/", "/index.html")) {
            val response = sendHttp("GET", "http://127.0.0.1:${server.port}$path")
            assertEquals(200, response.statusCode(), "Expected 200 for $path")
            val contentType = response.headers().firstValue("content-type").orElse("")
            assertTrue(contentType.startsWith("text/html"), "Unexpected Content-Type '$contentType' for $path")
            assertEquals(
                "no-store",
                response.headers().firstValue("cache-control").orElse(""),
                "Expected Cache-Control: no-store for $path"
            )
            assertTrue(response.body().contains("<!DOCTYPE html>", ignoreCase = true))
        }
    }

    @Test
    fun `subpath mount serves index html and bare subpath redirects 302 preserving query`() {
        for (path in listOf("/Reader-webapp/", "/Reader-webapp/index.html")) {
            val response = sendHttp("GET", "http://127.0.0.1:${server.port}$path")
            assertEquals(200, response.statusCode(), "Expected 200 for $path")
            val contentType = response.headers().firstValue("content-type").orElse("")
            assertTrue(contentType.startsWith("text/html"), "Unexpected Content-Type '$contentType' for $path")
            assertEquals("no-store", response.headers().firstValue("cache-control").orElse(""))
        }

        val bareRedirect = sendHttp("GET", "http://127.0.0.1:${server.port}/Reader-webapp")
        assertEquals(302, bareRedirect.statusCode())
        assertEquals("/Reader-webapp/", bareRedirect.headers().firstValue("location").orElse(""))
        assertEquals("no-store", bareRedirect.headers().firstValue("cache-control").orElse(""))

        val queryRedirect = sendHttp("GET", "http://127.0.0.1:${server.port}/Reader-webapp?mode=test&v=2")
        assertEquals(302, queryRedirect.statusCode())
        assertEquals(
            "/Reader-webapp/?mode=test&v=2",
            queryRedirect.headers().firstValue("location").orElse("")
        )
    }

    @Test
    fun `serves accurate mime types supports head and rejects unsupported methods with 405`() {
        val css = sendHttp("GET", "${server.rootUrl}style.css")
        assertEquals(200, css.statusCode())
        assertEquals("text/css; charset=utf-8", css.headers().firstValue("content-type").orElse(""))

        val manifest = sendHttp("GET", "${server.rootUrl}manifest.webmanifest")
        assertEquals(200, manifest.statusCode())
        assertEquals("application/manifest+json; charset=utf-8", manifest.headers().firstValue("content-type").orElse(""))

        val icon = sendHttp("GET", "${server.rootUrl}icons/icon-192.png")
        assertEquals(200, icon.statusCode())
        assertEquals("image/png", icon.headers().firstValue("content-type").orElse(""))

        val headResp = sendHttp("HEAD", "${server.rootUrl}style.css")
        assertEquals(200, headResp.statusCode())
        assertEquals("text/css; charset=utf-8", headResp.headers().firstValue("content-type").orElse(""))
        assertTrue(headResp.headers().firstValue("content-length").orElse("0").toLong() > 0L)
        assertEquals("", headResp.body())

        val postResp = sendHttp("POST", "${server.rootUrl}index.html")
        assertEquals(405, postResp.statusCode())
        assertEquals("no-store", postResp.headers().firstValue("cache-control").orElse(""))
    }

    @Test
    fun `returns 400 bad request on malformed percent encoding and invalid utf-8 sequences`() {
        // Raw socket for URI-syntax-invalid escapes that java.net.URI rejects client-side
        assertEquals(400, sendRawRequestStatus("GET /%E0%A4%A HTTP/1.1"))
        assertEquals(400, sendRawRequestStatus("GET /%ZZ HTTP/1.1"))

        // Valid URI syntax but invalid UTF-8 byte sequences caught by LocalPwaServer's strict decoder
        val ffResp = sendHttp("GET", "http://127.0.0.1:${server.port}/%FF")
        assertEquals(400, ffResp.statusCode())
        assertEquals("no-store", ffResp.headers().firstValue("cache-control").orElse(""))

        val truncatedUtf8 = sendHttp("GET", "http://127.0.0.1:${server.port}/%E0%A4")
        assertEquals(400, truncatedUtf8.statusCode())
    }

    @Test
    fun `returns 403 forbidden on path traversal null bytes backslashes and escaping symlinks`(@TempDir tempDir: Path) {
        assertEquals(403, sendHttp("GET", "http://127.0.0.1:${server.port}/%2e%2e/etc/passwd").statusCode())
        assertEquals(
            403,
            sendHttp("GET", "http://127.0.0.1:${server.port}/Reader-webapp/%2e%2e/%2e%2e/etc/passwd").statusCode()
        )
        assertEquals(403, sendHttp("GET", "http://127.0.0.1:${server.port}/%5c..").statusCode())
        assertEquals(403, sendHttp("GET", "http://127.0.0.1:${server.port}/%00").statusCode())
        assertEquals(403, sendRawRequestStatus("GET /../etc/passwd HTTP/1.1"))

        // Symlink escaping canonical root directory must also return 403
        val servedRoot = Files.createDirectories(tempDir.resolve("served"))
        val outsideFile = Files.writeString(tempDir.resolve("secret.txt"), "top-secret")
        Files.writeString(servedRoot.resolve("index.html"), "<!DOCTYPE html><title>ok</title>")
        Files.createSymbolicLink(servedRoot.resolve("escape.txt"), outsideFile)

        LocalPwaServer(servedRoot).use { isolatedServer ->
            val escapeResp = sendHttp("GET", "${isolatedServer.rootUrl}escape.txt")
            assertEquals(403, escapeResp.statusCode())
        }
    }

    @Test
    fun `returns 404 not found on missing root and subpath files`() {
        val rootMissing = sendHttp("GET", "${server.rootUrl}nonexistent-resource-404.txt")
        assertEquals(404, rootMissing.statusCode())
        assertEquals("no-store", rootMissing.headers().firstValue("cache-control").orElse(""))

        val subpathMissing = sendHttp("GET", "${server.subpathUrl}nonexistent-resource-404.txt")
        assertEquals(404, subpathMissing.statusCode())
        assertEquals("no-store", subpathMissing.headers().firstValue("cache-control").orElse(""))
    }

    @Test
    fun `playwright chromium smoke loads app at root mount cleanly with zero errors and zero persistence`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop(mount = LocalPwaServer.Mount.ROOT)).use { session ->
            session.openRoot()
            assertEquals(TestFixtures.EXPECTED_TITLE, session.page.title())
            assertTrue(session.page.locator("#pasteArea").isVisible)
            session.assertNoConsoleOrPageErrors()
            session.assertZeroPersistence()
        }
    }

    @Test
    fun `playwright chromium smoke loads app at subpath mount with reachable manifest and icons`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop(mount = LocalPwaServer.Mount.SUBPATH)).use { session ->
            session.openSubpath()
            assertEquals(TestFixtures.EXPECTED_TITLE, session.page.title())
            assertTrue(session.page.locator("#pasteArea").isVisible)

            val manifestStatus = session.page.evaluate(
                "async () => (await fetch('./manifest.webmanifest')).status"
            ) as Int
            assertEquals(200, manifestStatus, "manifest.webmanifest should be reachable under /Reader-webapp/")

            for (iconPath in TestFixtures.MANIFEST_ICONS) {
                val iconStatus = session.page.evaluate(
                    "async (p) => (await fetch('./' + p)).status",
                    iconPath
                ) as Int
                assertEquals(200, iconStatus, "Icon $iconPath should be reachable under /Reader-webapp/")
            }

            session.assertNoConsoleOrPageErrors()
            session.assertZeroPersistence()
        }
    }

    private fun sendHttp(method: String, url: String): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create(url))
        val request = when (method) {
            "GET" -> builder.GET().build()
            "HEAD" -> builder.method("HEAD", HttpRequest.BodyPublishers.noBody()).build()
            "POST" -> builder.POST(HttpRequest.BodyPublishers.noBody()).build()
            else -> builder.method(method, HttpRequest.BodyPublishers.noBody()).build()
        }
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    }

    private fun sendRawRequestStatus(requestLine: String): Int {
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5_000
            val raw = "$requestLine\r\nHost: 127.0.0.1:${server.port}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(raw.toByteArray(StandardCharsets.ISO_8859_1))
            socket.getOutputStream().flush()
            val statusLine = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1))
                .readLine()
                ?: error("Server closed connection without HTTP status line for: $requestLine")
            val parts = statusLine.split(" ")
            assertTrue(parts.size >= 2, "Unexpected HTTP status line: $statusLine")
            return parts[1].toInt()
        }
    }
}
