package io.reader.tts

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.Node

internal data class TextRun(
    val node: Node,
    val block: Element?,
    val afterBr: Boolean,
    val nonWs: Boolean
)

internal data class TokenizedDomResult(
    val spans: MutableList<HTMLElement?>,
    val meta: MutableList<WordSpanRange>,
    val text: String
)

internal data class LazyChunkEntry(
    val element: Element,
    val startWordIndex: Int,
    val endWordIndex: Int,
    val startCharOffset: Int,
    val endCharOffset: Int,
    var tokenized: Boolean = false
)

internal object DomTokenizer {
    private val BLOCK_TAGS = setOf(
        "P", "H1", "H2", "H3", "H4", "H5", "H6",
        "LI", "BLOCKQUOTE", "PRE", "TD", "TH", "TR", "TABLE"
    )

    fun collectTextRuns(root: Node): List<TextRun> {
        val runs = ArrayList<TextRun>()
        var sawBr = false

        fun visit(node: Node, currentBlock: Element?) {
            val type = node.nodeType.toInt()
            if (type == 3) {
                val value = node.nodeValue ?: return
                if (value.isEmpty()) return
                val nonWs = TtsCore.hasNonWhitespace(value)
                runs.add(TextRun(node, currentBlock, sawBr, nonWs))
                if (nonWs) sawBr = false
                return
            }
            if (type != 1 && type != 11) return

            var nextBlock = currentBlock
            if (type == 1) {
                val el = node as Element
                val tag = el.tagName.uppercase()
                if (tag == "SCRIPT" || tag == "STYLE") return
                if (tag == "BR") {
                    sawBr = true
                    return
                }
                if (tag in BLOCK_TAGS) {
                    nextBlock = el
                    sawBr = false
                }
            }

            var child = node.firstChild
            while (child != null) {
                visit(child, nextBlock)
                child = child.nextSibling
            }
        }

        visit(root, null)
        return runs
    }

    fun unwrapExistingWordSpans(container: Element, doc: Document) {
        val existing = container.querySelectorAll(".tts-word")
        if (existing.length == 0) return
        for (i in 0 until existing.length) {
            val span = existing.item(i) ?: continue
            val parent = span.parentNode ?: continue
            parent.replaceChild(doc.createTextNode(span.textContent.orEmpty()), span)
        }
        container.normalize()
    }

    fun tokenizeReaderDom(
        container: Element,
        doc: Document,
        startWordIndex: Int = 0,
        skipUnwrap: Boolean = false
    ): TokenizedDomResult {
        val wordSpans = ArrayList<HTMLElement?>()
        val wordMeta = ArrayList<WordSpanRange>()
        if (!skipUnwrap) {
            unwrapExistingWordSpans(container, doc)
        }

        val runs = collectTextRuns(container)
        val spanTemplate = doc.createElement("span") as HTMLElement
        spanTemplate.classList.add("tts-word")

        var lastBlockElement: Element? = null
        val textSb = StringBuilder()
        var currentLen = 0
        var trailingWhitespace = false
        var trailingNewlines = 0
        var pendingBreak = ""

        for (run in runs) {
            val textNode = run.node
            val text = textNode.nodeValue ?: continue
            if (text.isEmpty()) continue
            val parentBlock = run.block
            val afterBr = run.afterBr

            if (!run.nonWs) {
                if (currentLen > 0) {
                    if (afterBr || (pendingBreak == "\n" && (text.contains('\n') || text.contains('\r')))) {
                        pendingBreak = "\n"
                    } else if (pendingBreak.isEmpty()) {
                        pendingBreak = " "
                    }
                }
                continue
            }

            val startsWithWs = TtsCore.isWhitespaceAt(text, 0)

            if (currentLen > 0 && (parentBlock != null || lastBlockElement != null) && parentBlock !== lastBlockElement) {
                if (trailingNewlines < 2) {
                    val needed = 2 - trailingNewlines
                    textSb.append(if (needed == 2) "\n\n" else "\n")
                    currentLen += needed
                    trailingNewlines = 2
                    trailingWhitespace = true
                }
                pendingBreak = ""
            } else if (currentLen > 0 && (afterBr || pendingBreak == "\n")) {
                if (trailingNewlines < 1 && !startsWithWs) {
                    textSb.append('\n')
                    currentLen += 1
                    trailingNewlines = 1
                    trailingWhitespace = true
                }
                pendingBreak = ""
            } else if (currentLen > 0 && pendingBreak.isNotEmpty() && !trailingWhitespace && !startsWithWs) {
                textSb.append(' ')
                currentLen += 1
                trailingWhitespace = true
                trailingNewlines = 0
                pendingBreak = ""
            } else {
                pendingBreak = ""
            }
            lastBlockElement = parentBlock

            val fragment = doc.createDocumentFragment()
            val tLen = text.length
            var i = 0
            var lastIndex = 0

            while (i < tLen) {
                while (i < tLen && TtsCore.isWhitespaceAt(text, i)) i += 1
                if (i >= tLen) break

                if (i > lastIndex) {
                    val ws = text.substring(lastIndex, i)
                    fragment.appendChild(doc.createTextNode(ws))
                    textSb.append(ws)
                    currentLen += ws.length
                    val lastChar = ws[ws.length - 1]
                    trailingWhitespace = TtsCore.isWhitespaceChar(lastChar)
                    trailingNewlines = if (lastChar == '\n') {
                        if (ws.length >= 2 && ws[ws.length - 2] == '\n') 2 else 1
                    } else 0
                }

                val wordStartPos = i
                while (i < tLen && !TtsCore.isWhitespaceAt(text, i)) i += 1
                val wordText = text.substring(wordStartPos, i)

                val span = spanTemplate.cloneNode(false) as HTMLElement
                val wordIndex = startWordIndex + wordMeta.size
                span.setAttribute("data-word-idx", wordIndex.toString())
                span.textContent = wordText
                fragment.appendChild(span)

                val wordStart = currentLen
                textSb.append(wordText)
                currentLen += wordText.length
                val wordEnd = currentLen
                wordSpans.add(span)
                wordMeta.add(WordSpanRange(wordStart, wordEnd, wordIndex))
                lastIndex = i
                trailingWhitespace = false
                trailingNewlines = 0
            }

            if (lastIndex < tLen) {
                val trailing = text.substring(lastIndex)
                fragment.appendChild(doc.createTextNode(trailing))
                textSb.append(trailing)
                currentLen += trailing.length
                val lastChar = trailing[trailing.length - 1]
                trailingWhitespace = TtsCore.isWhitespaceChar(lastChar)
                trailingNewlines = if (lastChar == '\n') {
                    if (trailing.length >= 2 && trailing[trailing.length - 2] == '\n') 2 else 1
                } else 0
            }

            textNode.parentNode?.replaceChild(fragment, textNode)
        }

        return TokenizedDomResult(wordSpans, wordMeta, textSb.toString())
    }

    class LazyChunkIndexer(private val container: Element) {
        private val chunkEls = ArrayList<Element>()
        private val chunkIndexByEl = HashMap<Element, Int>()
        val chunkEntries = ArrayList<LazyChunkEntry>()
        val wordMeta = ArrayList<WordSpanRange>()
        val wordSpans = ArrayList<HTMLElement?>()

        private val fullTextSb = StringBuilder()
        private var lastBlockElement: Element? = null
        private var currentLen = 0
        private var trailingWhitespace = false
        private var trailingNewlines = 0
        private var pendingBreak = ""

        val text: String get() = fullTextSb.toString()

        init {
            syncChunkElements()
        }

        private fun syncChunkElements() {
            val children = container.children
            for (i in chunkEls.size until children.length) {
                val el = children.item(i) ?: continue
                chunkIndexByEl[el] = i
                chunkEls.add(el)
            }
        }

        fun hasMore(): Boolean {
            syncChunkElements()
            return chunkEntries.size < chunkEls.size
        }

        fun indexNextChunk(): LazyChunkEntry? {
            syncChunkElements()
            val chunkIdx = chunkEntries.size
            if (chunkIdx >= chunkEls.size) return null

            val chunkEl = chunkEls[chunkIdx]
            val startWordIndex = wordMeta.size
            val chunkCharStart = currentLen
            val runs = collectTextRuns(chunkEl)

            for (run in runs) {
                val text = run.node.nodeValue ?: continue
                if (text.isEmpty()) continue
                val parentBlock = run.block
                val afterBr = run.afterBr

                if (!run.nonWs) {
                    if (currentLen > 0) {
                        if (afterBr || (pendingBreak == "\n" && (text.contains('\n') || text.contains('\r')))) {
                            pendingBreak = "\n"
                        } else if (pendingBreak.isEmpty()) {
                            pendingBreak = " "
                        }
                    }
                    continue
                }

                val startsWithWs = TtsCore.isWhitespaceAt(text, 0)

                if (currentLen > 0 && (parentBlock != null || lastBlockElement != null) && parentBlock !== lastBlockElement) {
                    if (trailingNewlines < 2) {
                        val needed = 2 - trailingNewlines
                        fullTextSb.append(if (needed == 2) "\n\n" else "\n")
                        currentLen += needed
                        trailingNewlines = 2
                        trailingWhitespace = true
                    }
                    pendingBreak = ""
                } else if (currentLen > 0 && (afterBr || pendingBreak == "\n")) {
                    if (trailingNewlines < 1 && !startsWithWs) {
                        fullTextSb.append('\n')
                        currentLen += 1
                        trailingNewlines = 1
                        trailingWhitespace = true
                    }
                    pendingBreak = ""
                } else if (currentLen > 0 && pendingBreak.isNotEmpty() && !trailingWhitespace && !startsWithWs) {
                    fullTextSb.append(' ')
                    currentLen += 1
                    trailingWhitespace = true
                    trailingNewlines = 0
                    pendingBreak = ""
                } else {
                    pendingBreak = ""
                }
                lastBlockElement = parentBlock

                val tLen = text.length
                var i = 0
                var lastIndex = 0
                while (i < tLen) {
                    while (i < tLen && TtsCore.isWhitespaceAt(text, i)) i += 1
                    if (i >= tLen) break

                    if (i > lastIndex) {
                        val ws = text.substring(lastIndex, i)
                        fullTextSb.append(ws)
                        currentLen += ws.length
                        val lastChar = ws[ws.length - 1]
                        trailingWhitespace = TtsCore.isWhitespaceChar(lastChar)
                        trailingNewlines = if (lastChar == '\n') {
                            if (ws.length >= 2 && ws[ws.length - 2] == '\n') 2 else 1
                        } else 0
                    }

                    val wordStartPos = i
                    while (i < tLen && !TtsCore.isWhitespaceAt(text, i)) i += 1
                    val wordText = text.substring(wordStartPos, i)
                    val wordIndex = wordMeta.size
                    val wordStart = currentLen
                    fullTextSb.append(wordText)
                    currentLen += wordText.length
                    wordMeta.add(WordSpanRange(wordStart, currentLen, wordIndex, chunkIdx))
                    wordSpans.add(null)
                    lastIndex = i
                    trailingWhitespace = false
                    trailingNewlines = 0
                }

                if (lastIndex < tLen) {
                    val trailing = text.substring(lastIndex)
                    fullTextSb.append(trailing)
                    currentLen += trailing.length
                    val lastChar = trailing[trailing.length - 1]
                    trailingWhitespace = TtsCore.isWhitespaceChar(lastChar)
                    trailingNewlines = if (lastChar == '\n') {
                        if (trailing.length >= 2 && trailing[trailing.length - 2] == '\n') 2 else 1
                    } else 0
                }
            }

            val entry = LazyChunkEntry(
                element = chunkEl,
                startWordIndex = startWordIndex,
                endWordIndex = wordMeta.size,
                startCharOffset = chunkCharStart,
                endCharOffset = currentLen,
                tokenized = false
            )
            chunkEntries.add(entry)
            return entry
        }

        fun indexUpToChunk(targetChunkIdx: Int) {
            syncChunkElements()
            while (chunkEntries.size <= targetChunkIdx && chunkEntries.size < chunkEls.size) {
                indexNextChunk()
            }
        }

        fun indexUpToWord(targetWordIdx: Int) {
            syncChunkElements()
            while (wordMeta.size <= targetWordIdx && chunkEntries.size < chunkEls.size) {
                indexNextChunk()
            }
        }

        fun tokenizeChunkIndex(chunkIdx: Int, doc: Document): Boolean {
            indexUpToChunk(chunkIdx)
            val entry = chunkEntries.getOrNull(chunkIdx) ?: return false
            if (entry.tokenized) return false
            entry.tokenized = true
            val result = tokenizeReaderDom(
                container = entry.element,
                doc = doc,
                startWordIndex = entry.startWordIndex,
                skipUnwrap = true
            )
            for (i in result.spans.indices) {
                val idx = entry.startWordIndex + i
                if (idx in wordSpans.indices) {
                    wordSpans[idx] = result.spans[i]
                }
            }
            return true
        }

        fun tokenizeElement(element: Element, doc: Document): Boolean {
            val chunkEl = element.closest(".reader-chunk") ?: return false
            syncChunkElements()
            val chunkIdx = chunkIndexByEl[chunkEl] ?: return false
            return tokenizeChunkIndex(chunkIdx, doc)
        }
    }

    fun createLazyChunkIndexer(container: Element): LazyChunkIndexer? {
        val children = container.children
        if (children.length == 0) return null
        val first = children.item(0) ?: return null
        if (!first.classList.contains("reader-chunk")) return null
        return LazyChunkIndexer(container)
    }
}
