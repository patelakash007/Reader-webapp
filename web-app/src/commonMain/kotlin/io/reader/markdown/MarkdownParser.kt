package io.reader.markdown

import io.reader.core.AppConstants

data class MarkdownChunk(val html: String, val isLast: Boolean)

interface ChunkedMarkdownStream {
    val usesFallback: Boolean
    val isDone: Boolean
    fun nextChunk(targetChars: Int? = null): MarkdownChunk?
    fun renderAll(): String
}

object MarkdownParser {
    private fun formatWithCommas(n: Int): String {
        val raw = n.toString()
        if (raw.length <= 3) return raw
        val sb = StringBuilder(raw.length + 3)
        val firstGroup = raw.length % 3
        for (i in raw.indices) {
            if (i > 0 && (i - firstGroup) % 3 == 0) sb.append(',')
            sb.append(raw[i])
        }
        return sb.toString()
    }

    fun enforceExtractedTextLimit(text: String, sourceLabel: String = "pasted text"): String {
        if (text.length > AppConstants.MAX_EXTRACTED_TEXT_CHARS) {
            throw IllegalArgumentException(
                "This $sourceLabel contains too much extracted text for the browser reader. " +
                    "Limit is ${formatWithCommas(AppConstants.MAX_EXTRACTED_TEXT_CHARS)} characters."
            )
        }
        return text
    }

    fun normalizeSafeLinkHref(rawHref: String?): String? = UrlSanitizer.normalizeSafeLinkHref(rawHref)

    fun isSmartHeading(line: String): Boolean = HeadingSlugifier.isSmartHeading(line)

    fun slugifyHeading(text: String, lineIndex: Int): String =
        HeadingSlugifier.slugify(text).ifEmpty { "heading-$lineIndex" }

    fun parseMarkdownToHtml(markdown: String, smartHeadings: Boolean = true): String {
        if (markdown.isEmpty()) return ""
        if (FastMarkdownScanner.hasReferenceLinkDefs(markdown)) {
            return JetBrainsMarkdownFallback.renderBlock(
                src = markdown.replace("\r\n", "\n").replace('\r', '\n'),
                startLine = 0,
                allocator = HeadingIdAllocator(),
                smartHeadings = smartHeadings
            )
        }
        return FastMarkdownScanner.BlockScanner(markdown, smartHeadings).renderAll()
    }

    fun createChunkedMarkdownStream(
        markdown: String,
        targetChars: Int = 24_000,
        firstChunkChars: Int = targetChars,
        smartHeadings: Boolean = true
    ): ChunkedMarkdownStream {
        if (markdown.isEmpty()) {
            return object : ChunkedMarkdownStream {
                override val usesFallback: Boolean = false
                override val isDone: Boolean = true
                override fun nextChunk(targetChars: Int?): MarkdownChunk? = null
                override fun renderAll(): String = ""
            }
        }
        if (FastMarkdownScanner.hasReferenceLinkDefs(markdown)) {
            return object : ChunkedMarkdownStream {
                private var emitted = false
                override val usesFallback: Boolean = true
                override val isDone: Boolean get() = emitted
                override fun nextChunk(targetChars: Int?): MarkdownChunk? {
                    if (emitted) return null
                    emitted = true
                    val html = parseMarkdownToHtml(markdown, smartHeadings)
                    return MarkdownChunk(html, isLast = true)
                }

                override fun renderAll(): String = nextChunk()?.html.orEmpty()
            }
        }
        val defaultTargetChars = targetChars
        val scanner = FastMarkdownScanner.BlockScanner(markdown, smartHeadings)
        return object : ChunkedMarkdownStream {
            private var emittedFirst = false
            override val usesFallback: Boolean = false
            override val isDone: Boolean get() = scanner.isDone
            override fun nextChunk(targetChars: Int?): MarkdownChunk? {
                if (scanner.isDone) return null
                val budget = targetChars ?: if (!emittedFirst) firstChunkChars else defaultTargetChars
                emittedFirst = true
                val html = scanner.nextChunkHtml(budget)
                return MarkdownChunk(html, isLast = scanner.isDone)
            }

            override fun renderAll(): String {
                val sb = StringBuilder()
                while (!scanner.isDone) {
                    val part = scanner.nextChunkHtml(targetChars)
                    if (part.isEmpty()) break
                    sb.append(part)
                }
                return sb.toString()
            }
        }
    }
}
