package io.reader.tts

import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DomTokenizerTest {

    private fun withHost(html: String, block: (HTMLElement) -> Unit) {
        val host = document.createElement("div") as HTMLElement
        host.innerHTML = html
        document.body!!.appendChild(host)
        try {
            block(host)
        } finally {
            host.remove()
        }
    }

    @Test
    fun tokenizeReaderDomWrapsWordsRespectsBlocksBrAndSkipsScriptStyle() {
        withHost(
            """
            <h1>Title One</h1>
            <p>Hello <strong>bold</strong> world<br>next line</p>
            <script>ignoredScriptToken()</script>
            <style>.ignored { color: red; }</style>
            <ul><li>Item alpha</li></ul>
            """.trimIndent()
        ) { host ->
            val result = DomTokenizer.tokenizeReaderDom(host, document)

            assertFalse(result.text.contains("ignoredScriptToken"), result.text)
            assertFalse(result.text.contains("ignored"), result.text)
            assertEquals("Title One\n\nHello bold world\nnext line\n\nItem alpha", result.text)

            val expectedWords = listOf("Title", "One", "Hello", "bold", "world", "next", "line", "Item", "alpha")
            assertEquals(expectedWords.size, result.meta.size)
            assertEquals(expectedWords.size, result.spans.size)

            for (i in expectedWords.indices) {
                val meta = result.meta[i]
                assertEquals(i, meta.wordIndex)
                assertEquals(expectedWords[i], result.text.substring(meta.startOffset, meta.endOffset))
                val span = assertNotNull(result.spans[i])
                assertEquals(expectedWords[i], span.textContent)
                assertEquals(i.toString(), span.getAttribute("data-word-idx"))
            }

            // Re-tokenizing must unwrap existing spans first and yield identical text and indices
            val second = DomTokenizer.tokenizeReaderDom(host, document)
            assertEquals(result.text, second.text)
            assertEquals(result.meta.map { it.startOffset to it.endOffset }, second.meta.map { it.startOffset to it.endOffset })
            assertEquals(expectedWords.size, host.querySelectorAll(".tts-word").length)
        }
    }

    @Test
    fun lazyChunkIndexerMatchesFullTokenizationAndWrapsOnDemand() {
        val chunkHtml = """
            <div class="reader-chunk"><h2>Chapter One</h2><p>Alpha beta.</p></div>
            <div class="reader-chunk"><p>Gamma delta<br>epsilon.</p></div>
            <div class="reader-chunk"><blockquote>Zeta eta</blockquote></div>
        """.trimIndent()

        // Ground-truth full DOM tokenization
        var fullText = ""
        var fullOffsets: List<Pair<Int, Int>> = emptyList()
        withHost(chunkHtml) { fullHost ->
            val fullRes = DomTokenizer.tokenizeReaderDom(fullHost, document)
            fullText = fullRes.text
            fullOffsets = fullRes.meta.map { it.startOffset to it.endOffset }
        }

        withHost(chunkHtml) { lazyHost ->
            val indexer = assertNotNull(DomTokenizer.createLazyChunkIndexer(lazyHost))
            assertTrue(indexer.hasMore())
            assertEquals(0, lazyHost.querySelectorAll(".tts-word").length)

            // Index chunk 0 only
            val firstEntry = assertNotNull(indexer.indexNextChunk())
            assertEquals(0, firstEntry.startWordIndex)
            assertEquals(4, firstEntry.endWordIndex) // Chapter, One, Alpha, beta.
            assertEquals(0, lazyHost.querySelectorAll(".tts-word").length, "Indexing must not mutate DOM spans yet")

            // Hovering/tokenizing chunk 1 indexes up to chunk 1 and wraps only chunk 1
            val chunk1Child = lazyHost.children.item(1)!!.querySelector("p")!!
            assertTrue(indexer.tokenizeElement(chunk1Child, document))
            assertFalse(indexer.tokenizeElement(chunk1Child, document), "Second tokenize on same chunk must be a no-op")
            assertEquals(3, lazyHost.children.item(1)!!.querySelectorAll(".tts-word").length)
            assertEquals(0, lazyHost.children.item(0)!!.querySelectorAll(".tts-word").length)

            // Index remaining chunks and verify exact parity with full tokenization
            while (indexer.hasMore()) {
                indexer.indexNextChunk()
            }
            assertNull(indexer.indexNextChunk())
            assertEquals(fullText, indexer.text)
            assertEquals(fullOffsets, indexer.wordMeta.map { it.startOffset to it.endOffset })

            // Tokenize chunk 0 and verify data-word-idx continuity across chunks
            assertTrue(indexer.tokenizeChunkIndex(0, document))
            assertTrue(indexer.tokenizeChunkIndex(2, document))
            val allSpans = lazyHost.querySelectorAll(".tts-word")
            assertEquals(fullOffsets.size, allSpans.length)
            for (i in 0 until allSpans.length) {
                val span = allSpans.item(i) as HTMLElement
                assertEquals(i.toString(), span.getAttribute("data-word-idx"))
            }
        }
    }

    @Test
    fun createLazyChunkIndexerReturnsNullForNonChunkedContent() {
        withHost("<p>Plain non-chunked paragraph</p>") { host ->
            assertNull(DomTokenizer.createLazyChunkIndexer(host))
        }
        withHost("") { host ->
            assertNull(DomTokenizer.createLazyChunkIndexer(host))
        }
    }

    @Test
    fun bareTopLevelTextBetweenBlocksGetsParagraphSeparation() {
        val html = """<div class="reader-chunk"><p>First paragraph</p>&lt;div&gt;raw&lt;/div&gt;<p>Second paragraph</p></div>"""
        withHost(html) { host ->
            val fullRes = DomTokenizer.tokenizeReaderDom(host, document)
            assertEquals("First paragraph\n\n<div>raw</div>\n\nSecond paragraph", fullRes.text)
        }
        withHost(html) { lazyHost ->
            val indexer = assertNotNull(DomTokenizer.createLazyChunkIndexer(lazyHost))
            while (indexer.hasMore()) indexer.indexNextChunk()
            assertEquals("First paragraph\n\n<div>raw</div>\n\nSecond paragraph", indexer.text)
        }
    }
}
