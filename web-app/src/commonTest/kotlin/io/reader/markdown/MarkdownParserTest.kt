package io.reader.markdown

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class MarkdownParserTest {

    @Test
    fun headingsAtxSetextSmartAndReservedIds() {
        val md = """
            # App
            ## Toolbar
            ## Toolbar
            Setext Level One
            ================
            Setext Level Two
            ----------------

            CHAPTER ONE OVERVIEW

            NOTE: THIS SHOULD NOT BE A HEADING

            CPU AND GPU

            MULTILINE ALL CAPS
            SECOND LINE
        """.trimIndent()
        val html = MarkdownParser.parseMarkdownToHtml(md)
        // Reserved IDs ("app", "toolbar") must be suffixed
        assertTrue(html.contains("<h1 id=\"app-1\">App</h1>"), "Expected reserved id collision avoidance: $html")
        assertTrue(html.contains("<h2 id=\"toolbar-1\">Toolbar</h2>"), html)
        assertTrue(html.contains("<h2 id=\"toolbar-2\">Toolbar</h2>"), html)
        assertTrue(html.contains("<h1 id=\"setext-level-one\">Setext Level One</h1>"), html)
        assertTrue(html.contains("<h2 id=\"setext-level-two\">Setext Level Two</h2>"), html)
        assertTrue(html.contains("<h2 id=\"chapter-one-overview\">CHAPTER ONE OVERVIEW</h2>"), html)
        assertTrue(html.contains("<p>NOTE: THIS SHOULD NOT BE A HEADING</p>"), html)
        assertTrue(html.contains("<p>CPU AND GPU</p>"), html)
        assertFalse(html.contains("<h2 id=\"multiline"), "Multi-line ALL-CAPS must stay a paragraph: $html")
    }

    @Test
    fun unicodeHeadingSlugification() {
        val html = MarkdownParser.parseMarkdownToHtml("# Café Résumé 日本語\n# Café Résumé 日本語")
        assertTrue(html.contains("id=\"café-résumé-日本語\""), html)
        assertTrue(html.contains("id=\"café-résumé-日本語-1\""), html)
    }

    @Test
    fun xssAndUrlSanitizationDefense() {
        assertNull(MarkdownParser.normalizeSafeLinkHref("javascript:alert(1)"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("&#106;avascript:alert(1)"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("java&colon;script:alert(1)"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("data:text/html,<script>alert(1)</script>"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("vbscript:msgbox(1)"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("file:///etc/passwd"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("//evil.example/payload"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("https://example.com/a\u0007b"))
        assertEquals("https://example.com/a%20b?x=1&amp;y=2", MarkdownParser.normalizeSafeLinkHref("https://example.com/a%20b?x=1&y=2"))
        assertEquals("#section-1", MarkdownParser.normalizeSafeLinkHref("#section-1"))
        assertEquals("/local/path", MarkdownParser.normalizeSafeLinkHref("/local/path"))
        assertEquals("mailto:user@example.com", MarkdownParser.normalizeSafeLinkHref("mailto:user@example.com"))

        val xssMd = """
            <script>alert('xss')</script>

            <img src=x onerror=alert(1)>

            [bad](javascript:alert(1))
            [entity](&#106;avascript:alert(1))
            [proto](//evil.example/x)
            [good](https://example.com/path?a=1&b=2)
            [anchor](#top)
            ![alt <tag>](https://evil.example/img.png)
        """.trimIndent()
        val html = MarkdownParser.parseMarkdownToHtml(xssMd)
        assertFalse(html.contains("<script>"), html)
        assertFalse(html.contains("<img"), html)
        assertFalse(html.contains("javascript:"), html)
        assertTrue(html.contains("&lt;script&gt;"), html)
        assertTrue(html.contains("<a href=\"https://example.com/path?a=1&amp;b=2\" target=\"_blank\" rel=\"noopener noreferrer\">good</a>"), html)
        assertTrue(html.contains("<a href=\"#top\">anchor</a>"), html)
        assertTrue(html.contains("[Image: alt &lt;tag&gt;]"), html)
    }

    @Test
    fun uppercaseAutolinksAndNoNestedLinks() {
        val html = MarkdownParser.parseMarkdownToHtml("Visit WWW.EXAMPLE.COM and HTTP://EXAMPLE.ORG/TEST")
        assertTrue(html.contains("href=\"http://WWW.EXAMPLE.COM\""), html)
        assertTrue(html.contains("href=\"HTTP://EXAMPLE.ORG/TEST\""), html)
        assertTrue(html.contains("rel=\"noopener noreferrer\""), html)

        val nested = MarkdownParser.parseMarkdownToHtml("[outer [inner](https://inner.example)](https://outer.example)")
        // Ensure no nested <a> inside <a>
        val openCount = Regex("<a\\b").findAll(nested).count()
        val closeCount = Regex("</a>").findAll(nested).count()
        assertEquals(openCount, closeCount, nested)
        assertFalse(Regex("<a\\b[^>]*>[^<]*<a\\b").containsMatchIn(nested), "Nested anchor found: $nested")

        // Bare URL followed by HTML-escaped quote or angle bracket must stop before the entity
        val quoteUrl = MarkdownParser.parseMarkdownToHtml("WWW.EXAMPLE.COM/a\"b and HTTP://EXAMPLE.ORG/c<d")
        assertTrue(quoteUrl.contains("<a href=\"http://WWW.EXAMPLE.COM/a\" target=\"_blank\" rel=\"noopener noreferrer\">WWW.EXAMPLE.COM/a</a>&quot;b"), quoteUrl)
        assertTrue(quoteUrl.contains("<a href=\"HTTP://EXAMPLE.ORG/c\" target=\"_blank\" rel=\"noopener noreferrer\">HTTP://EXAMPLE.ORG/c</a>&lt;d"), quoteUrl)
    }

    @Test
    fun angleBracketAutolinksRejectNonSchemesAndLinkDestinationsUnescapeBackslashes() {
        val nonScheme = MarkdownParser.parseMarkdownToHtml("See </foo:bar> and <#foo:bar> and <https://example.com/ok>")
        assertFalse(nonScheme.contains("href=\"/foo:bar\""), nonScheme)
        assertFalse(nonScheme.contains("href=\"#foo:bar\""), nonScheme)
        assertTrue(nonScheme.contains("&lt;/foo:bar&gt;"), nonScheme)
        assertTrue(nonScheme.contains("&lt;#foo:bar&gt;"), nonScheme)
        assertTrue(nonScheme.contains("<a href=\"https://example.com/ok\" target=\"_blank\" rel=\"noopener noreferrer\">https://example.com/ok</a>"), nonScheme)

        val escapedDest = MarkdownParser.parseMarkdownToHtml("[parens](https://example.com/a\\(b\\))")
        assertTrue(escapedDest.contains("href=\"https://example.com/a(b)\""), escapedDest)

        // Loose task list separated by whitespace-only blank line uses <p> inside <li>
        val looseTaskList = "- [x] First\n   \n- [ ] Second\n\n[r]: https://example.com"
        val looseHtml = MarkdownParser.parseMarkdownToHtml(looseTaskList)
        assertTrue(looseHtml.contains("<li><p><input checked=\"\" disabled=\"\" type=\"checkbox\"> First</p></li>"), looseHtml)
    }

    @Test
    fun gfmTablesTaskListsEmphasisAndCode() {
        val md = """
            | Left | Center | Right |
            | :--- | :---: | ---: |
            | a | **b** | ~~c~~ |

            - [x] Done task
            - [ ] Open task
              - Nested item

            1. First
            2. Second

            ~~~kotlin
            val x = 1 < 2
            ~~~

            ***bold italic*** and `code <tag>`
        """.trimIndent()
        val html = MarkdownParser.parseMarkdownToHtml(md)
        assertTrue(html.contains("<div class=\"table-wrap\"><table>"), html)
        assertTrue(html.contains("<th align=\"left\">Left</th>"), html)
        assertTrue(html.contains("<th align=\"center\">Center</th>"), html)
        assertTrue(html.contains("<th align=\"right\">Right</th>"), html)
        assertTrue(html.contains("<td align=\"center\"><strong>b</strong></td>"), html)
        assertTrue(html.contains("<td align=\"right\"><del>c</del></td>"), html)
        assertTrue(html.contains("<input checked=\"\" disabled=\"\" type=\"checkbox\"> Done task"), html)
        assertTrue(html.contains("<input disabled=\"\" type=\"checkbox\"> Open task"), html)
        assertTrue(html.contains("<ul><li>Nested item</li></ul>"), html)
        assertTrue(html.contains("<pre><code class=\"language-kotlin\">val x = 1 &lt; 2\n</code></pre>"), html)
        assertTrue(html.contains("<em><strong>bold italic</strong></em>") || html.contains("<strong><em>bold italic</em></strong>"), html)
        assertTrue(html.contains("<code>code &lt;tag&gt;</code>"), html)
    }

    @Test
    fun referenceLinksUseFallbackAndSanitize() {
        val md = """
            See [Safe Ref][safe], [Bad Ref][bad], and ~~struck~~.

            3. Third item
            4. Fourth item

            [safe]: https://example.com/ref
            [bad]: javascript:alert(1)
        """.trimIndent()
        val stream = MarkdownParser.createChunkedMarkdownStream(md)
        assertTrue(stream.usesFallback)
        val html = stream.renderAll()
        assertTrue(html.contains("<a href=\"https://example.com/ref\" target=\"_blank\" rel=\"noopener noreferrer\">Safe Ref</a>"), html)
        assertTrue(html.contains("<del>struck</del>"), html)
        assertTrue(html.contains("<ol start=\"3\">"), html)
        assertFalse(html.contains("javascript:"), html)
        assertTrue(html.contains("Bad Ref"), html)
        assertFalse(html.contains("<body>"), html)
    }

    @Test
    fun referenceLinkInsideCodeFenceDoesNotTriggerFallback() {
        val md = """
            ```
            [not-a-ref]: https://example.com
            ```

            Normal paragraph.
        """.trimIndent()
        val stream = MarkdownParser.createChunkedMarkdownStream(md)
        assertFalse(stream.usesFallback)
        val html = stream.renderAll()
        assertTrue(html.contains("<p>Normal paragraph.</p>"), html)
    }

    @Test
    fun chunkedStreamMatchesFullRenderAndEnforcesLimit() {
        val md = (1..200).joinToString("\n\n") { i -> "## Section $i\n\nParagraph number $i with **bold** and [link](https://example.com/$i)." }
        val full = MarkdownParser.parseMarkdownToHtml(md)
        val stream = MarkdownParser.createChunkedMarkdownStream(md, targetChars = 2_000, firstChunkChars = 1_000)
        assertFalse(stream.usesFallback)
        val chunks = ArrayList<String>()
        while (!stream.isDone) {
            val c = stream.nextChunk() ?: break
            chunks.add(c.html)
        }
        assertTrue(chunks.size > 3, "Expected multiple chunks, got ${chunks.size}")
        assertEquals(full, chunks.joinToString(""))

        val maxOk = "a".repeat(1_000_000)
        assertEquals(1_000_000, MarkdownParser.enforceExtractedTextLimit(maxOk).length)
        assertFailsWith<IllegalArgumentException> {
            MarkdownParser.enforceExtractedTextLimit("a".repeat(1_000_001), "pasted text")
        }
    }

    @Test
    fun pathologicalEmphasisAnd5000DuplicateHeadingsLinearTime() {
        val mark = TimeSource.Monotonic.markNow()
        val dupHeadings = (1..5_000).joinToString("\n") { "# Repeated Heading" }
        val dupHtml = MarkdownParser.parseMarkdownToHtml(dupHeadings)
        assertTrue(dupHtml.contains("id=\"repeated-heading-4999\""))

        val pathological = "*a ".repeat(4_000) + "_b ".repeat(4_000) + "[x".repeat(4_000) + "(y".repeat(4_000)
        val pathHtml = MarkdownParser.parseMarkdownToHtml(pathological)
        assertTrue(pathHtml.isNotEmpty())
        val elapsedMs = mark.elapsedNow().inWholeMilliseconds
        assertTrue(elapsedMs < 5_000, "Stress test exceeded budget: ${elapsedMs}ms")
        assertNotEquals(0, ReservedDomIds.ALL.size)
        assertEquals(48, ReservedDomIds.ALL.size)
    }
}
