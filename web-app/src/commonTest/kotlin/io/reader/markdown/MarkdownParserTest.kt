package io.reader.markdown

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
    }

    @Test
    fun emptyWhitespaceAndCrlfNormalization() {
        assertEquals("", MarkdownParser.parseMarkdownToHtml(""))
        assertEquals("", MarkdownParser.parseMarkdownToHtml("   \n\t\n  "))

        val emptyStream = MarkdownParser.createChunkedMarkdownStream("")
        assertFalse(emptyStream.usesFallback)
        assertTrue(emptyStream.isDone)
        assertNull(emptyStream.nextChunk())
        assertEquals("", emptyStream.renderAll())

        val crlf = "# Title\r\n\r\nLine one\r\nLine two\rParagraph after lone CR"
        val html = MarkdownParser.parseMarkdownToHtml(crlf)
        assertTrue(html.contains("<h1 id=\"title\">Title</h1>"), html)
        assertTrue(html.contains("<p>Line one\nLine two\nParagraph after lone CR</p>"), html)
    }

    @Test
    fun blockquotesCodeBlocksHardBreaksAndBackslashEscapes() {
        val md = """
            > Outer quote
            > > Nested quote
            >
            > - Quoted list item

                indentedCode(1 < 2)

            ````markdown
            ```
            nested fence
            ```
            ````

            ```
            unclosed fence at eof

        """.trimIndent()
        val html = MarkdownParser.parseMarkdownToHtml(md)
        assertTrue(html.contains("<blockquote>"), html)
        assertTrue(html.contains("Outer quote"), html)
        assertTrue(html.contains("Nested quote"), html)
        assertTrue(html.contains("<li>Quoted list item</li>"), html)
        assertTrue(html.contains("<pre><code>indentedCode(1 &lt; 2)\n</code></pre>"), html)
        assertTrue(html.contains("<pre><code class=\"language-markdown\">```\nnested fence\n```\n</code></pre>"), html)
        assertTrue(html.contains("<pre><code>unclosed fence at eof"), html)

        val fastInlineMd = "Hard break  \nNext line\\\nThird line and \\*not italic\\* and \\[not link\\](x)"
        val fastInlineHtml = MarkdownParser.parseMarkdownToHtml(fastInlineMd)
        assertTrue(fastInlineHtml.contains("<br>"), fastInlineHtml)
        assertFalse(fastInlineHtml.contains("<em>"), fastInlineHtml)
        assertTrue(fastInlineHtml.contains("*not italic*"), fastInlineHtml)
        assertTrue(fastInlineHtml.contains("[not link](x)"), fastInlineHtml)

        val fallbackInlineMd = "Hard break  \nSee https://example.com and \\*literal\\*"
        val fallbackInlineHtml = MarkdownParser.parseMarkdownToHtml(fallbackInlineMd)
        assertTrue(fallbackInlineHtml.contains("<br>") || fallbackInlineHtml.contains("<br />"), fallbackInlineHtml)
        assertFalse(fallbackInlineHtml.contains("<em>"), fallbackInlineHtml)
        assertTrue(fallbackInlineHtml.contains("*literal*"), fallbackInlineHtml)
    }

    @Test
    fun linksAutolinksBackpedalingAndCodeIsolation() {
        val md = """
            Balanced: [Wiki](https://en.wikipedia.org/wiki/Kotlin_(programming_language) "Kotlin title")

            Angle dest: [Spaced](<https://example.com/a b>)

            Email: <reader@example.com>

            Bare punctuation: Visit https://example.com/test_(1), or https://example.com/end.

            In code: `https://should-not-link.example` and `WWW.NO-LINK.COM`

            ```
            https://also-not-a-link.example
            ```
        """.trimIndent()
        val html = MarkdownParser.parseMarkdownToHtml(md)
        assertTrue(
            html.contains("""<a href="https://en.wikipedia.org/wiki/Kotlin_(programming_language)" target="_blank" rel="noopener noreferrer">Wiki</a>"""),
            html
        )
        assertTrue(
            html.contains("""<a href="https://example.com/a%20b" target="_blank" rel="noopener noreferrer">Spaced</a>"""),
            html
        )
        assertTrue(
            html.contains("""<a href="mailto:reader@example.com" target="_blank" rel="noopener noreferrer">reader@example.com</a>"""),
            html
        )
        assertTrue(
            html.contains("""<a href="https://example.com/test_(1)" target="_blank" rel="noopener noreferrer">https://example.com/test_(1)</a>,"""),
            html
        )
        assertTrue(
            html.contains("""<a href="https://example.com/end" target="_blank" rel="noopener noreferrer">https://example.com/end</a>."""),
            html
        )
        assertTrue(html.contains("<code>https://should-not-link.example</code>"), html)
        assertTrue(html.contains("<code>WWW.NO-LINK.COM</code>"), html)
        assertFalse(html.contains("href=\"https://should-not-link.example\""), html)
        assertFalse(html.contains("href=\"https://also-not-a-link.example\""), html)
    }

    @Test
    fun urlSanitizerHandlesSchemesEntitiesUnicodeControlCharsAndSurrogates() {
        // Allowed schemes (case-insensitive)
        assertEquals("HTTPS://EXAMPLE.COM/path", MarkdownParser.normalizeSafeLinkHref("  HTTPS://EXAMPLE.COM/path  "))
        assertEquals("ftp://files.example.org/pub", MarkdownParser.normalizeSafeLinkHref("ftp://files.example.org/pub"))
        assertEquals("MAILTO:hi@example.com", MarkdownParser.normalizeSafeLinkHref("MAILTO:hi@example.com"))

        // Unicode percent-encoding without double-encoding existing %20
        assertEquals(
            "https://example.com/caf%C3%A9%20menu",
            MarkdownParser.normalizeSafeLinkHref("https://example.com/café%20menu")
        )

        // Rejected schemes, obfuscated entities, control chars, and unpaired surrogates
        assertNull(MarkdownParser.normalizeSafeLinkHref(null))
        assertNull(MarkdownParser.normalizeSafeLinkHref("   "))
        assertNull(MarkdownParser.normalizeSafeLinkHref("&#x6a;avascript:alert(1)"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("java&#x09;script:alert(1)"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("tel:+1234567890"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("blob:https://example.com/123"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("https://example.com/a\u0000b"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("https://example.com/a\u007Fb"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("https://example.com/\uD83D"))
        assertNull(MarkdownParser.normalizeSafeLinkHref("https://example.com/\uDE00"))

        // Valid astral surrogate pair encodes cleanly to 4-byte UTF-8 percent sequence
        assertEquals(
            "https://example.com/%F0%9F%98%80",
            MarkdownParser.normalizeSafeLinkHref("https://example.com/\uD83D\uDE00")
        )
    }

    @Test
    fun smartHeadingBoundariesAndSlugFallback() {
        // Smart heading boundary rules
        assertFalse(MarkdownParser.isSmartHeading("ABC")) // len < 4
        assertTrue(MarkdownParser.isSmartHeading("INTRO")) // single word >= 4 chars
        assertFalse(MarkdownParser.isSmartHeading("A".repeat(56))) // len > 55
        assertFalse(MarkdownParser.isSmartHeading("PLEASE READ THIS"))
        assertFalse(MarkdownParser.isSmartHeading("WARNING HIGH VOLTAGE"))
        assertFalse(MarkdownParser.isSmartHeading("CAUTION SLIPPERY"))
        assertFalse(MarkdownParser.isSmartHeading("DO NOT ENTER"))
        assertFalse(MarkdownParser.isSmartHeading("NOTICE TO READERS"))
        assertFalse(MarkdownParser.isSmartHeading("HTML OR CSS"))

        // smartHeadings = false leaves ALL-CAPS line as paragraph
        val disabled = MarkdownParser.parseMarkdownToHtml("CHAPTER ONE OVERVIEW", smartHeadings = false)
        assertTrue(disabled.contains("<p>CHAPTER ONE OVERVIEW</p>"), disabled)
        assertFalse(disabled.contains("<h2"), disabled)

        // Punctuation/emoji-only heading falls back to heading-<lineIndex>
        val symHtml = MarkdownParser.parseMarkdownToHtml("# !!!\n\n## 😀🎉")
        assertTrue(symHtml.contains("<h1 id=\"heading-0\">!!!</h1>"), symHtml)
        assertTrue(symHtml.contains("<h2 id=\"heading-2\">😀🎉</h2>"), symHtml)
    }

    @Test
    fun raggedTablesEscapedPipesAndFallbackStreamExhaustion() {
        val md = """
            | Col A | Col B |
            | --- | --- |
            | a \| b | `x \| y` |
            | only one |
            | one | two | extra |
        """.trimIndent()
        val html = MarkdownParser.parseMarkdownToHtml(md)
        assertTrue(html.contains("<div class=\"table-wrap\"><table>"), html)
        assertTrue(html.contains("a | b"), html)
        assertTrue(html.contains("<code>x | y</code>"), html)
        assertTrue(html.contains("only one"), html)

        // Fallback stream emits once and returns null thereafter
        val refMd = "Read [Docs][d].\n\n[d]: https://example.com/docs"
        val stream = MarkdownParser.createChunkedMarkdownStream(refMd)
        assertTrue(stream.usesFallback)
        assertFalse(stream.isDone)
        val first = stream.nextChunk()
        assertTrue(first != null && first.isLast)
        assertTrue(stream.isDone)
        assertNull(stream.nextChunk())
    }

    @Test
    fun inlineHtmlAutolinksBlockIsolationAndCompactRefDefs() {
        // Fast-path: non-tag '<' must not swallow formatting; invalid autolink chars must be rejected
        val fastAngleHtml = MarkdownParser.parseMarkdownToHtml(
            "See <letter **bold**> and <https://example.com> and <foo<bar> and <ftp:a<b+c>"
        )
        assertTrue(fastAngleHtml.contains("&lt;letter <strong>bold</strong>&gt;"), fastAngleHtml)
        assertTrue(fastAngleHtml.contains("""<a href="https://example.com" target="_blank" rel="noopener noreferrer">https://example.com</a>"""), fastAngleHtml)
        assertTrue(fastAngleHtml.contains("&lt;foo&lt;bar&gt;"), fastAngleHtml)
        assertTrue(fastAngleHtml.contains("&lt;ftp:a&lt;b+c&gt;"), fastAngleHtml)

        // Fallback path: invalid angle-bracket autolink with '<' must not create href with '<bar'
        val badAutolink = MarkdownParser.parseMarkdownToHtml("<https://example.com<bar>")
        assertFalse(badAutolink.contains("href=\"https://example.com<bar\""), badAutolink)
        assertFalse(badAutolink.contains("example.com%3Cbar"), badAutolink)

        // Angle-bracket autolink display text must render HTML entities literally
        val entityLink = MarkdownParser.parseMarkdownToHtml("<https://example.com?a=1&copy;>")
        assertTrue(entityLink.contains(""">https://example.com?a=1&amp;copy;</a>"""), entityLink)

        // Inline fallback with leading block syntax in headings/tables must not emit nested block elements
        val headingUrl = MarkdownParser.parseMarkdownToHtml("## 1. Visit https://example.com")
        assertTrue(headingUrl.contains("<h2 "), headingUrl)
        assertTrue(headingUrl.contains("""href="https://example.com""""), headingUrl)
        assertFalse(headingUrl.contains("<ol"), headingUrl)
        assertFalse(headingUrl.contains("<li"), headingUrl)

        val tableBlockPrefix = MarkdownParser.parseMarkdownToHtml(
            "| - https://example.com |\n| --- |\n| > https://example.org |"
        )
        assertFalse(tableBlockPrefix.contains("<ul"), tableBlockPrefix)
        assertFalse(tableBlockPrefix.contains("<blockquote"), tableBlockPrefix)
        assertTrue(tableBlockPrefix.contains("""href="https://example.com""""), tableBlockPrefix)
        assertTrue(tableBlockPrefix.contains("""href="https://example.org""""), tableBlockPrefix)

        // Escaped raw HTML and image placeholders must not linkify embedded URLs
        val rawBlockHtml = MarkdownParser.parseMarkdownToHtml("<div>https://evil.example</div>")
        assertFalse(rawBlockHtml.contains("<a "), rawBlockHtml)
        assertTrue(rawBlockHtml.contains("&lt;div&gt;https://evil.example&lt;/div&gt;"), rawBlockHtml)

        val inlineImgHtml = MarkdownParser.parseMarkdownToHtml(
            "Text <img src=https://evil.example/a.png> and ![see https://evil.example/b](https://img.example/x.png) and https://good.example"
        )
        assertFalse(inlineImgHtml.contains("href=\"https://evil.example"), inlineImgHtml)
        assertTrue(inlineImgHtml.contains("""href="https://good.example""""), inlineImgHtml)

        // Empty-host bare URLs stay plain text while valid www/http URLs still linkify
        val emptyHosts = MarkdownParser.parseMarkdownToHtml("Empty hosts: https://, http://! ftp://? www.foo WWW.FOO")
        assertFalse(emptyHosts.contains("<a "), emptyHosts)
        val validWww = MarkdownParser.parseMarkdownToHtml("Valid: www.example.com and WWW.EXAMPLE.ORG")
        assertTrue(validWww.contains("""href="http://www.example.com""""), validWww)
        assertTrue(validWww.contains("""href="http://WWW.EXAMPLE.ORG""""), validWww)

        // Reference link definitions without space after ]: and with lone CR line endings
        val compactRef = MarkdownParser.createChunkedMarkdownStream("See [ex][ex].\n\n[ex]:https://example.com/compact")
        assertTrue(compactRef.usesFallback)
        assertTrue(compactRef.renderAll().contains("""href="https://example.com/compact""""), compactRef.renderAll())

        val crRef = MarkdownParser.createChunkedMarkdownStream("See [cr][cr].\r\r[cr]: https://example.com/cr")
        assertTrue(crRef.usesFallback)
        assertTrue(crRef.renderAll().contains("""href="https://example.com/cr""""), crRef.renderAll())
    }

    @Test
    fun htmlBlockInterruptsParagraphWithoutSentinelLeakOrNestedParagraphs() {
        val paraHtml = MarkdownParser.parseMarkdownToHtml("Visit https://example.com\n<div>hello</div>")
        assertFalse(paraHtml.contains('\uE000'), "Sentinel leaked into HTML: $paraHtml")
        assertFalse(paraHtml.contains("<p><p>"), "Nested <p> emitted: $paraHtml")
        assertTrue(paraHtml.contains("""href="https://example.com""""), paraHtml)
        assertTrue(paraHtml.contains("&lt;div&gt;hello&lt;/div&gt;"), paraHtml)

        val commentHtml = MarkdownParser.parseMarkdownToHtml("Visit https://example.com\n<!-- note -->")
        assertFalse(commentHtml.contains('\uE000'), commentHtml)
        assertFalse(commentHtml.contains("<p><p>"), commentHtml)
        assertTrue(commentHtml.contains("&lt;!-- note --&gt;"), commentHtml)

        val quoteHtml = MarkdownParser.parseMarkdownToHtml("> Visit https://example.com\n<div>hello</div>")
        assertFalse(quoteHtml.contains('\uE000'), quoteHtml)
        assertFalse(quoteHtml.contains("<p><p>"), quoteHtml)
        assertTrue(quoteHtml.contains("<blockquote>"), quoteHtml)
        assertTrue(quoteHtml.contains("&lt;div&gt;hello&lt;/div&gt;"), quoteHtml)

        // Inline tag like <span> on line 2 must NOT interrupt the paragraph
        val inlineSpan = MarkdownParser.parseMarkdownToHtml("Line one\n<span>inline</span>")
        assertEquals("<p>Line one\n&lt;span&gt;inline&lt;/span&gt;</p>\n", inlineSpan)
    }

    @Test
    fun angleBracketScanningIsLinearTimeAndFastPathMatchesFallbackParity() {
        val mark = TimeSource.Monotonic.markNow()
        val anglePayload = "<".repeat(40_000) + ">"
        val angleHtml = MarkdownParser.parseMarkdownToHtml(anglePayload)
        assertTrue(angleHtml.contains("&lt;&lt;"))

        val angleDestPayload = "[a](<".repeat(10_000) + "\na>)"
        val angleDestHtml = MarkdownParser.parseMarkdownToHtml(angleDestPayload)
        assertTrue(angleDestHtml.isNotEmpty())
        val elapsedMs = mark.elapsedNow().inWholeMilliseconds
        assertTrue(elapsedMs < 2_000, "Angle-bracket stress test took ${elapsedMs}ms")

        // Image alt strips inline formatting on fast path just like fallback path
        val imgFast = MarkdownParser.parseMarkdownToHtml("![see **bold** alt](https://example.com/a.png)")
        assertTrue(imgFast.contains("[Image: see bold alt]"), imgFast)

        // Empty fenced code block emits empty <code></code> body
        val emptyFence = MarkdownParser.parseMarkdownToHtml("```\n```")
        assertEquals("<pre><code></code></pre>\n", emptyFence)
    }

    @Test
    fun multilineHtmlBlocksWithBlankLinesAndRejectedAutolinkParity() {
        // CommonMark Type 2 HTML comment with internal blank line stays escaped literally
        val commentWithBlank = "<!--\nline 1\n\n**not bold**\n-->\n\nAfter comment."
        val commentHtml = MarkdownParser.parseMarkdownToHtml(commentWithBlank)
        assertFalse(commentHtml.contains("<strong>"), commentHtml)
        assertTrue(commentHtml.contains("&lt;!--"), commentHtml)
        assertTrue(commentHtml.contains("**not bold**"), commentHtml)
        assertTrue(commentHtml.contains("<p>After comment.</p>"), commentHtml)

        // CommonMark Type 1 <script> block with internal blank line stays escaped literally
        val scriptWithBlank = "<script>\nconst a = 1;\n\n*not italic*\n</script>\n\nAfter script."
        val scriptHtml = MarkdownParser.parseMarkdownToHtml(scriptWithBlank)
        assertFalse(scriptHtml.contains("<script>"), scriptHtml)
        assertFalse(scriptHtml.contains("<em>"), scriptHtml)
        assertTrue(scriptHtml.contains("&lt;script&gt;"), scriptHtml)
        assertTrue(scriptHtml.contains("*not italic*"), scriptHtml)
        assertTrue(scriptHtml.contains("<p>After script.</p>"), scriptHtml)

        // Rejected angle-bracket autolink preserves escaped angle brackets on both fast and fallback paths
        val fastRejected = MarkdownParser.parseMarkdownToHtml("Bad <javascript:alert(1)> link")
        val fallbackRejected = MarkdownParser.parseMarkdownToHtml("Bad <javascript:alert(1)> and https://example.com")
        assertTrue(fastRejected.contains("&lt;javascript:alert(1)&gt;"), fastRejected)
        assertTrue(fallbackRejected.contains("&lt;javascript:alert(1)&gt;"), fallbackRejected)
        assertFalse(fastRejected.contains("href=\"javascript:"), fastRejected)
        assertFalse(fallbackRejected.contains("href=\"javascript:"), fallbackRejected)
    }
}
