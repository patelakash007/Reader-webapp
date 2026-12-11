package io.reader.markdown

import io.reader.core.CoreUtils

internal object FastMarkdownScanner {
    private val ASCII_PUNCT = BooleanArray(128).apply {
        for (ch in "!\"#\$%&'()*+,-./:;<=>?@[\\]^_`{|}~") {
            this[ch.code] = true
        }
    }

    private val INLINE_TRIGGER = BooleanArray(128).apply {
        for (ch in "`*_[!\\<&\"'~\n>") {
            this[ch.code] = true
        }
    }

    private val INLINE_ANY_SPECIAL_RE = Regex("[`*_!\\[\\\\<&\"'>~]| {2}\\n|://|www\\.|\\S@\\S", RegexOption.IGNORE_CASE)
    private val HAS_CLOSER_AST_RE = Regex("\\S\\*")
    private val HAS_CLOSER_UND_RE = Regex("\\S_")
    private val TABLE_DELIM_CELL_RE = Regex("^:?-{1,}:?$")
    private val EMAIL_AUTOLINK_RE = Regex("""^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$""")

    private fun isSpaceOrTab(code: Int): Boolean = code == 32 || code == 9

    private fun isAsciiLetter(code: Int): Boolean = code in 65..90 || code in 97..122

    private fun isTagNameChar(code: Int): Boolean = isAsciiLetter(code) || code in 48..57 || code == 45

    private fun isHtmlTagWs(code: Int): Boolean = code == 32 || code == 9 || code == 10

    private fun isAttrNameStart(code: Int): Boolean = isAsciiLetter(code) || code == 95 || code == 58

    private fun isAttrNameChar(code: Int): Boolean =
        isAttrNameStart(code) || code in 48..57 || code == 46 || code == 45

    private fun isWsChar(code: Int): Boolean =
        code == 32 || code == 9 || code == 10 || code == 13 || code == 12 || code == 160

    private fun isPunctCode(code: Int): Boolean {
        if (code < 128) return ASCII_PUNCT[code]
        return when (code.toChar().category) {
            CharCategory.DASH_PUNCTUATION,
            CharCategory.START_PUNCTUATION,
            CharCategory.END_PUNCTUATION,
            CharCategory.CONNECTOR_PUNCTUATION,
            CharCategory.OTHER_PUNCTUATION,
            CharCategory.INITIAL_QUOTE_PUNCTUATION,
            CharCategory.FINAL_QUOTE_PUNCTUATION,
            CharCategory.MATH_SYMBOL,
            CharCategory.CURRENCY_SYMBOL,
            CharCategory.MODIFIER_SYMBOL,
            CharCategory.OTHER_SYMBOL -> true
            else -> false
        }
    }

    private fun unescapeMarkdownPunctuation(str: String): String {
        val firstSlash = str.indexOf('\\')
        if (firstSlash == -1) return str
        val len = str.length
        val sb = StringBuilder(len)
        var i = 0
        while (i < len) {
            if (str[i] == '\\' && i + 1 < len) {
                val next = str[i + 1].code
                if (next < 128 && ASCII_PUNCT[next]) {
                    sb.append(str[i + 1])
                    i += 2
                    continue
                }
            }
            sb.append(str[i])
            i += 1
        }
        return sb.toString()
    }

    fun escapeMarkdownText(text: String): String {
        val len = text.length
        var result: StringBuilder? = null
        var lastIndex = 0
        var i = 0
        while (i < len) {
            val code = text[i].code
            val replacement: String? = when (code) {
                38 -> { // '&'
                    var j = i + 1
                    var isEntity = false
                    if (j < len && text[j].code == 35) { // '#'
                        j += 1
                        if (j < len && (text[j] == 'x' || text[j] == 'X')) {
                            j += 1
                            val hexStart = j
                            while (j < len && j - hexStart < 7) {
                                val c = text[j].code
                                if (c in 48..57 || c in 65..70 || c in 97..102) j += 1 else break
                            }
                            if (j > hexStart && j < len && text[j] == ';') isEntity = true
                        } else {
                            val decStart = j
                            while (j < len && j - decStart < 8) {
                                val c = text[j].code
                                if (c in 48..57) j += 1 else break
                            }
                            if (j > decStart && j < len && text[j] == ';') isEntity = true
                        }
                    } else {
                        val nameStart = j
                        while (j < len && j - nameStart < 32) {
                            val c = text[j].code
                            if (c in 65..90 || c in 97..122 || c in 48..57) j += 1 else break
                        }
                        if (j > nameStart && j < len && text[j] == ';') isEntity = true
                    }
                    if (isEntity) {
                        i = j + 1
                        continue
                    }
                    "&amp;"
                }
                60 -> "&lt;"
                62 -> "&gt;"
                34 -> "&quot;"
                39 -> "&#39;"
                else -> null
            }
            if (replacement != null) {
                val sb = result ?: StringBuilder(len + 16).also { result = it }
                if (lastIndex != i) sb.append(text, lastIndex, i)
                sb.append(replacement)
                lastIndex = i + 1
            }
            i += 1
        }
        val sb = result ?: return text
        if (lastIndex < len) sb.append(text, lastIndex, len)
        return sb.toString()
    }

    fun escapeCodeHtml(text: String): String {
        val len = text.length
        var result: StringBuilder? = null
        var lastIndex = 0
        for (i in 0 until len) {
            val replacement = when (text[i].code) {
                38 -> "&amp;"
                60 -> "&lt;"
                62 -> "&gt;"
                34 -> "&quot;"
                39 -> "&#39;"
                else -> continue
            }
            val sb = result ?: StringBuilder(len + 16).also { result = it }
            if (lastIndex != i) sb.append(text, lastIndex, i)
            sb.append(replacement)
            lastIndex = i + 1
        }
        val sb = result ?: return text
        if (lastIndex < len) sb.append(text, lastIndex, len)
        return sb.toString()
    }

    private fun findMatchingCodeSpanClose(src: String, start: Int, tickCount: Int): Int {
        val len = src.length
        var i = start
        while (i < len) {
            val idx = src.indexOf('`', i)
            if (idx == -1) return -1
            var end = idx + 1
            while (end < len && src[end] == '`') end += 1
            if (end - idx == tickCount) return idx
            i = end
        }
        return -1
    }

    private fun parseCodeSpanContent(raw: String): String {
        val normalized = if (raw.contains('\n')) raw.replace('\n', ' ') else raw
        if (normalized.length >= 2 && normalized[0] == ' ' && normalized[normalized.length - 1] == ' ') {
            var allSpaces = true
            for (i in 0 until normalized.length) {
                if (normalized[i] != ' ') {
                    allSpaces = false
                    break
                }
            }
            if (!allSpaces) return normalized.substring(1, normalized.length - 1)
        }
        return normalized
    }

    private fun buildBracketMatchMap(src: String): HashMap<Int, Int> {
        val len = src.length
        val map = HashMap<Int, Int>()
        val stack = ArrayList<Int>()
        val failedTicks = HashSet<Int>()
        var p = 0
        while (p < len) {
            val c = src[p].code
            if (c == 92 && p + 1 < len) {
                p += 2
                continue
            }
            if (c == 96) {
                var te = p + 1
                while (te < len && src[te] == '`') te += 1
                val tickCount = te - p
                if (tickCount !in failedTicks) {
                    val cl = findMatchingCodeSpanClose(src, te, tickCount)
                    if (cl != -1) {
                        p = cl + tickCount
                        continue
                    }
                    failedTicks.add(tickCount)
                }
                p = te
                continue
            }
            if (c == 91) {
                stack.add(p)
            } else if (c == 93 && stack.isNotEmpty()) {
                map[stack.removeAt(stack.lastIndex)] = p
            }
            p += 1
        }
        return map
    }

    private data class ParenMatch(val destEnd: Int, val closeParen: Int, val hasTitle: Boolean)

    private fun buildParenMatchMap(src: String, startFrom: Int): HashMap<Int, ParenMatch> {
        val len = src.length
        val map = HashMap<Int, ParenMatch>()
        val stack = ArrayList<Int>()
        var p = startFrom
        while (p < len) {
            val c = src[p].code
            if (c == 92 && p + 1 < len) {
                p += 2
                continue
            }
            if (c == 40) {
                stack.add(p)
                while (p + 1 < len && isSpaceOrTab(src[p + 1].code)) p += 1
            } else if (c == 41 && stack.isNotEmpty()) {
                val openPos = stack.removeAt(stack.lastIndex)
                map[openPos] = ParenMatch(p, p, false)
            } else if (c == 32 || c == 9 || c == 10 || c == 13) {
                val wsPos = p
                while (p + 1 < len && isWsChar(src[p + 1].code)) p += 1
                if (stack.isNotEmpty() && p + 1 < len) {
                    val nextChar = src[p + 1].code
                    if (nextChar == 41) {
                        val openPos = stack.removeAt(stack.lastIndex)
                        map[openPos] = ParenMatch(wsPos, p + 1, false)
                        p += 1
                    } else if (nextChar == 34 || nextChar == 39 || nextChar == 40) {
                        val openPos = stack.removeAt(stack.lastIndex)
                        map[openPos] = ParenMatch(wsPos, -1, true)
                    }
                }
                stack.clear()
            }
            p += 1
        }
        return map
    }

    private fun findMatchingTildeClose(
        src: String,
        start: Int,
        count: Int,
        failedTickCounts: MutableSet<Int>?
    ): Int {
        val len = src.length
        var p = start
        while (p < len) {
            val c = src[p].code
            if (c == 92 && p + 1 < len) {
                p += 2
                continue
            }
            if (c == 96) {
                var te = p + 1
                while (te < len && src[te] == '`') te += 1
                val tc = te - p
                if (failedTickCounts == null || tc !in failedTickCounts) {
                    val cl = findMatchingCodeSpanClose(src, te, tc)
                    if (cl != -1) {
                        p = cl + tc
                        continue
                    }
                    failedTickCounts?.add(tc)
                }
                p = te
                continue
            }
            if (c == 126) {
                var end = p + 1
                while (end < len && src[end] == '~') end += 1
                if (end - p == count && p > start && !isWsChar(src[p - 1].code)) {
                    return p
                }
                p = end
                continue
            }
            p += 1
        }
        return -1
    }

    fun parseInlineFast(src: String, extractPlain: Boolean = false, inLink: Boolean = false): InlineRenderResult {
        val len = src.length
        if (len == 0) return InlineRenderResult("", "")
        if (!INLINE_ANY_SPECIAL_RE.containsMatchIn(src)) {
            return InlineRenderResult(src, if (extractPlain) src else "")
        }

        val out = StringBuilder(len + 16)
        val plainOut = if (extractPlain) StringBuilder(len) else null
        var segs: ArrayList<String>? = null
        var plainParts: ArrayList<String>? = null

        var dSegIdx: ArrayList<Int>? = null
        var dPlainIdx: ArrayList<Int>? = null
        var dChar: ArrayList<Int>? = null
        var dOrig: ArrayList<Int>? = null
        var dCount: ArrayList<Int>? = null
        var dFlags: ArrayList<Int>? = null
        var dOpenTags: ArrayList<String>? = null
        var dCloseTags: ArrayList<String>? = null

        var hasAnyCloser = false
        var checkedAstCloser = 0
        var checkedUndCloser = 0
        var noCloseAngle = false
        var nextCloseAngle = -2
        var noCloseComment = false
        var noClosePi = false
        var noCloseCdata = false
        var noCloseSingleQuote = false
        var noCloseDoubleQuote = false
        var failedTickCounts: HashSet<Int>? = null
        var failedTildeMask = 0
        var lastLinkSep = -2
        var lastCloseParen = -2
        var bracketMatchMap: HashMap<Int, Int>? = null
        var parenMatchMap: HashMap<Int, ParenMatch>? = null
        var textStart = 0
        var plainSegDirty = false

        fun pushLiteral(str: String) {
            val s = segs
            if (s != null) s.add(str) else out.append(str)
        }

        fun pushPlain(str: String) {
            if (!extractPlain) return
            val pp = plainParts
            if (pp != null) pp.add(str) else plainOut?.append(str)
        }

        fun flushText(endIdx: Int) {
            if (endIdx <= textStart) return
            val chunk = if (textStart == 0 && endIdx == len) src else src.substring(textStart, endIdx)
            val escaped = if (plainSegDirty) escapeMarkdownText(chunk) else chunk
            pushLiteral(escaped)
            if (extractPlain) pushPlain(chunk)
            plainSegDirty = false
        }

        fun ensureDelimMode() {
            if (segs == null) {
                segs = ArrayList<String>().apply {
                    if (out.isNotEmpty()) {
                        add(out.toString())
                        out.setLength(0)
                    }
                }
                if (extractPlain) {
                    plainParts = ArrayList<String>().apply {
                        if (plainOut != null && plainOut.isNotEmpty()) {
                            add(plainOut.toString())
                            plainOut.setLength(0)
                        }
                    }
                }
                dSegIdx = ArrayList()
                dPlainIdx = ArrayList()
                dChar = ArrayList()
                dOrig = ArrayList()
                dCount = ArrayList()
                dFlags = ArrayList()
                dOpenTags = ArrayList()
                dCloseTags = ArrayList()
            }
        }

        fun matchInlineHtmlTagEnd(start: Int, closeAngle: Int): Int {
            if (start + 2 >= len) return -1
            val next = src[start + 1].code
            if (next == 47) { // '/' closing tag
                var p = start + 2
                if (!isAsciiLetter(src[p].code)) return -1
                p += 1
                while (p < len && isTagNameChar(src[p].code)) p += 1
                while (p < len && isHtmlTagWs(src[p].code)) p += 1
                return if (p < len && src[p] == '>') p else -1
            }
            if (next == 33) { // '!' comment, CDATA, or declaration
                if (src.startsWith("<!--", start)) {
                    if (noCloseComment) return -1
                    val end = src.indexOf("-->", start + 4)
                    if (end == -1) {
                        noCloseComment = true
                        return -1
                    }
                    return end + 2
                }
                if (src.startsWith("<![CDATA[", start)) {
                    if (noCloseCdata) return -1
                    val end = src.indexOf("]]>", start + 9)
                    if (end == -1) {
                        noCloseCdata = true
                        return -1
                    }
                    return end + 2
                }
                if (start + 2 < closeAngle && isAsciiLetter(src[start + 2].code)) {
                    var p = start + 3
                    while (p < closeAngle && isAsciiLetter(src[p].code)) p += 1
                    return if (p < closeAngle && isHtmlTagWs(src[p].code)) closeAngle else -1
                }
                return -1
            }
            if (next == 63) { // '?' processing instruction
                if (noClosePi) return -1
                val end = src.indexOf("?>", start + 2)
                if (end == -1) {
                    noClosePi = true
                    return -1
                }
                return end + 1
            }
            if (isAsciiLetter(next)) {
                var p = start + 2
                while (p < len && isTagNameChar(src[p].code)) p += 1
                while (p < len) {
                    val wsStart = p
                    while (p < len && isHtmlTagWs(src[p].code)) p += 1
                    if (p >= len) return -1
                    val chCode = src[p].code
                    if (chCode == 62) return p
                    if (chCode == 47) return if (p + 1 < len && src[p + 1] == '>') p + 1 else -1
                    if (p == wsStart || !isAttrNameStart(chCode)) return -1
                    p += 1
                    while (p < len && isAttrNameChar(src[p].code)) p += 1
                    val afterName = p
                    while (p < len && isHtmlTagWs(src[p].code)) p += 1
                    if (p < len && src[p] == '=') {
                        p += 1
                        while (p < len && isHtmlTagWs(src[p].code)) p += 1
                        if (p >= len) return -1
                        val q = src[p]
                        if (q == '"' || q == '\'') {
                            if ((q == '\'' && noCloseSingleQuote) || (q == '"' && noCloseDoubleQuote)) return -1
                            val closeQ = src.indexOf(q, p + 1)
                            if (closeQ == -1) {
                                if (q == '\'') noCloseSingleQuote = true else noCloseDoubleQuote = true
                                return -1
                            }
                            p = closeQ + 1
                        } else {
                            val valStart = p
                            while (p < len) {
                                val vc = src[p].code
                                if (vc <= 32 || vc == 34 || vc == 39 || vc == 61 || vc == 60 || vc == 62 || vc == 96) {
                                    break
                                }
                                p += 1
                            }
                            if (p == valStart) return -1
                        }
                    } else {
                        p = afterName
                    }
                }
                return -1
            }
            return -1
        }

        var i = 0
        while (i < len) {
            val c = src[i].code
            if (c < 128 && !INLINE_TRIGGER[c]) {
                if (!inLink && (
                        (c == 58 && i + 2 < len && src[i + 1] == '/' && src[i + 2] == '/') ||
                            ((c == 119 || c == 87) && i + 3 < len &&
                                (src[i + 1].code or 32) == 119 &&
                                (src[i + 2].code or 32) == 119 &&
                                src[i + 3] == '.') ||
                            (c == 64 && i > 0 && i + 1 < len &&
                                !isWsChar(src[i - 1].code) && !isWsChar(src[i + 1].code))
                        )
                ) {
                    return JetBrainsMarkdownFallback.renderInline(src, extractPlain)
                }
                i += 1
                continue
            }
            if (c >= 128) {
                i += 1
                continue
            }
            if (c == 38 || c == 34 || c == 39 || c == 62) {
                plainSegDirty = true
                i += 1
                continue
            }
            if (c == 10) {
                if (i >= 2 && src[i - 1] == ' ' && src[i - 2] == ' ') {
                    var trimEnd = i
                    while (trimEnd > textStart && src[trimEnd - 1] == ' ') trimEnd -= 1
                    flushText(trimEnd)
                    pushLiteral("<br>")
                    pushPlain("\n")
                    i += 1
                    textStart = i
                    continue
                }
                i += 1
                continue
            }
            if (c == 92) {
                if (i + 1 < len) {
                    val next = src[i + 1].code
                    if (next < 128 && ASCII_PUNCT[next]) {
                        flushText(i)
                        val ch = src[i + 1].toString()
                        pushLiteral(escapeMarkdownText(ch))
                        pushPlain(ch)
                        i += 2
                        textStart = i
                        continue
                    }
                    if (next == 10) {
                        flushText(i)
                        pushLiteral("<br>")
                        pushPlain("\n")
                        i += 2
                        textStart = i
                        continue
                    }
                }
                i += 1
                continue
            }
            if (c == 96) {
                var tickEnd = i + 1
                while (tickEnd < len && src[tickEnd] == '`') tickEnd += 1
                val tickCount = tickEnd - i
                if (failedTickCounts == null || tickCount !in failedTickCounts) {
                    val closeIdx = findMatchingCodeSpanClose(src, tickEnd, tickCount)
                    if (closeIdx != -1) {
                        flushText(i)
                        val content = parseCodeSpanContent(src.substring(tickEnd, closeIdx))
                        pushLiteral("<code>${escapeCodeHtml(content)}</code>")
                        pushPlain(content)
                        i = closeIdx + tickCount
                        textStart = i
                        continue
                    }
                    if (failedTickCounts == null) failedTickCounts = HashSet()
                    failedTickCounts.add(tickCount)
                }
                i = tickEnd
                continue
            }
            if (c == 60) {
                if (i + 1 < len && !noCloseAngle) {
                    if (nextCloseAngle <= i) {
                        nextCloseAngle = src.indexOf('>', i + 1)
                        if (nextCloseAngle == -1) noCloseAngle = true
                    }
                    val closeAngle = nextCloseAngle
                    if (closeAngle != -1) {
                        var validAutolinkChars = closeAngle > i + 1
                        if (validAutolinkChars) {
                            for (ai in i + 1 until closeAngle) {
                                val ac = src[ai].code
                                if (ac <= 32 || ac == 60 || ac == 127) {
                                    validAutolinkChars = false
                                    break
                                }
                            }
                        }
                        if (validAutolinkChars) {
                            val inner = src.substring(i + 1, closeAngle)
                            val rawHref = when {
                                UrlSanitizer.isAllowedUrlScheme(inner) -> inner
                                inner.contains('@') && EMAIL_AUTOLINK_RE.matches(inner) -> "mailto:$inner"
                                else -> null
                            }
                            if (rawHref != null) {
                                flushText(i)
                                if (!inLink) {
                                    val safeHref = UrlSanitizer.normalizeSafeLinkHref(rawHref)
                                    if (safeHref != null) {
                                        pushLiteral("<a href=\"$safeHref\" target=\"_blank\" rel=\"noopener noreferrer\">${CoreUtils.escapeHtml(inner)}</a>")
                                    } else {
                                        pushLiteral(escapeCodeHtml(src.substring(i, closeAngle + 1)))
                                    }
                                } else {
                                    pushLiteral(CoreUtils.escapeHtml(inner))
                                }
                                pushPlain(inner)
                                i = closeAngle + 1
                                textStart = i
                                continue
                            }
                        }
                        val tagEnd = matchInlineHtmlTagEnd(i, closeAngle)
                        if (tagEnd != -1) {
                            flushText(i)
                            val rawTag = src.substring(i, tagEnd + 1)
                            pushLiteral(CoreUtils.escapeHtml(rawTag))
                            pushPlain(rawTag)
                            i = tagEnd + 1
                            textStart = i
                            continue
                        }
                    }
                }
                plainSegDirty = true
                i += 1
                continue
            }
            if (c == 91 || (c == 33 && i + 1 < len && src[i + 1] == '[')) {
                if (lastLinkSep == -2) lastLinkSep = src.lastIndexOf("](")
                if (i >= lastLinkSep) {
                    i += 1
                    continue
                }
                val isImage = c == 33
                val openIdx = if (isImage) i + 1 else i
                val labelStart = openIdx + 1
                var j = labelStart
                var bracketDepth = 1
                var hasNestedLink = false
                var labelSimple = true

                if (bracketMatchMap != null) {
                    val matchedClose = bracketMatchMap[openIdx]
                    if (matchedClose == null) {
                        i += 1
                        continue
                    }
                    j = matchedClose
                    bracketDepth = 0
                    labelSimple = false
                    val nestedIdx = src.indexOf('[', labelStart)
                    if (!isImage && nestedIdx != -1 && nestedIdx < j) {
                        hasNestedLink = true
                    }
                } else {
                    while (j < len && bracketDepth > 0) {
                        val cj = src[j].code
                        if (cj == 92 && j + 1 < len) {
                            labelSimple = false
                            j += 2
                            continue
                        }
                        if (cj == 96) {
                            labelSimple = false
                            var te = j + 1
                            while (te < len && src[te] == '`') te += 1
                            val tc = te - j
                            if (failedTickCounts == null || tc !in failedTickCounts) {
                                val cl = findMatchingCodeSpanClose(src, te, tc)
                                if (cl != -1) {
                                    j = cl + tc
                                    continue
                                }
                                if (failedTickCounts == null) failedTickCounts = HashSet()
                                failedTickCounts.add(tc)
                            }
                            j = te
                            continue
                        }
                        if (cj == 91) {
                            labelSimple = false
                            bracketDepth += 1
                            hasNestedLink = true
                        } else if (cj == 93) {
                            bracketDepth -= 1
                            if (bracketDepth == 0) break
                        } else if (cj < 128 && (INLINE_TRIGGER[cj] || cj == 58 || cj == 119 || cj == 87 || cj == 64)) {
                            labelSimple = false
                        }
                        j += 1
                    }
                    if (bracketDepth > 0 && len >= 64) {
                        bracketMatchMap = buildBracketMatchMap(src)
                    }
                }

                if (bracketDepth == 0 && j + 1 < len && src[j + 1] == '(') {
                    if (lastCloseParen == -2) lastCloseParen = src.lastIndexOf(')')
                    if (j + 1 >= lastCloseParen) {
                        i += 1
                        continue
                    }
                    var k = j + 2
                    while (k < len && isSpaceOrTab(src[k].code)) k += 1
                    var destStart = k
                    var destEnd = -1
                    var closeParen = -1
                    var hasTitle = false

                    if (k < len && src[k] == '<') {
                        var gt = -1
                        var pDest = k + 1
                        while (pDest < len) {
                            val chDest = src[pDest]
                            if (chDest == '\\' && pDest + 1 < len) {
                                pDest += 2
                                continue
                            }
                            if (chDest == '>') {
                                gt = pDest
                                break
                            }
                            if (chDest == '\n' || chDest == '<') {
                                break
                            }
                            pDest += 1
                        }
                        if (gt != -1) {
                            destStart = k + 1
                            destEnd = gt
                            k = gt + 1
                            while (k < len && isSpaceOrTab(src[k].code)) k += 1
                            if (k < len && src[k] == ')') closeParen = k else hasTitle = true
                        }
                    } else if (parenMatchMap != null) {
                        val matched = parenMatchMap[j + 1]
                        if (matched != null) {
                            destEnd = matched.destEnd
                            closeParen = matched.closeParen
                            hasTitle = matched.hasTitle
                        }
                    } else {
                        var parenDepth = 0
                        while (k < len) {
                            val ck = src[k].code
                            if (ck == 92 && k + 1 < len) {
                                k += 2
                                continue
                            }
                            if (ck == 40) {
                                parenDepth += 1
                            } else if (ck == 41) {
                                if (parenDepth == 0) {
                                    destEnd = k
                                    closeParen = k
                                    break
                                }
                                parenDepth -= 1
                            } else if (ck == 32 || ck == 9 || ck == 10) {
                                destEnd = k
                                while (k < len && isWsChar(src[k].code)) k += 1
                                if (k < len && src[k] == ')') {
                                    closeParen = k
                                } else if (k < len && (src[k] == '"' || src[k] == '\'' || src[k] == '(')) {
                                    hasTitle = true
                                }
                                break
                            }
                            k += 1
                        }
                        if (closeParen == -1 && !hasTitle && k >= len && len >= 64) {
                            parenMatchMap = buildParenMatchMap(src, j + 1)
                        }
                    }

                    if (hasTitle || (hasNestedLink && !isImage)) {
                        return JetBrainsMarkdownFallback.renderInline(src, extractPlain)
                    }

                    if (closeParen != -1 && destEnd >= destStart) {
                        flushText(i)
                        val label = src.substring(labelStart, j)
                        if (isImage) {
                            val alt = if (labelSimple) {
                                label
                            } else {
                                parseInlineFast(label, extractPlain = true, inLink = true).plain
                            }
                            val trimmedAlt = alt.trim()
                            pushLiteral("[Image: ${CoreUtils.escapeHtml(trimmedAlt.ifEmpty { "image" })}]")
                            pushPlain(trimmedAlt)
                        } else {
                            val rawHref = unescapeMarkdownPunctuation(src.substring(destStart, destEnd))
                            val safeHref = UrlSanitizer.normalizeSafeLinkHref(rawHref)
                            val innerRes = if (labelSimple) {
                                InlineRenderResult(label, label)
                            } else {
                                parseInlineFast(label, extractPlain, inLink = true)
                            }
                            if (safeHref == null) {
                                pushLiteral(innerRes.html)
                            } else if (safeHref[0] == '#') {
                                pushLiteral("<a href=\"$safeHref\">${innerRes.html}</a>")
                            } else {
                                pushLiteral("<a href=\"$safeHref\" target=\"_blank\" rel=\"noopener noreferrer\">${innerRes.html}</a>")
                            }
                            if (extractPlain) pushPlain(innerRes.plain)
                        }
                        i = closeParen + 1
                        textStart = i
                        continue
                    }
                }
                i += 1
                continue
            }
            if (c == 126) {
                var runEnd = i + 1
                while (runEnd < len && src[runEnd] == '~') runEnd += 1
                val count = runEnd - i
                if ((count == 1 || count == 2) &&
                    (failedTildeMask and count) == 0 &&
                    runEnd < len &&
                    !isWsChar(src[runEnd].code)
                ) {
                    if (failedTickCounts == null) failedTickCounts = HashSet()
                    val closeIdx = findMatchingTildeClose(src, runEnd, count, failedTickCounts)
                    if (closeIdx != -1 && closeIdx > runEnd) {
                        flushText(i)
                        val inner = src.substring(runEnd, closeIdx)
                        val innerRes = parseInlineFast(inner, extractPlain, inLink)
                        pushLiteral("<del>${innerRes.html}</del>")
                        if (extractPlain) pushPlain(innerRes.plain)
                        i = closeIdx + count
                        textStart = i
                        continue
                    }
                    failedTildeMask = failedTildeMask or count
                }
                i = runEnd
                continue
            }
            if (c == 42 || c == 95) {
                if (len >= 64) {
                    if (c == 42) {
                        if (checkedAstCloser == 0) checkedAstCloser = if (HAS_CLOSER_AST_RE.containsMatchIn(src)) 1 else -1
                        if (checkedAstCloser == -1) {
                            while (i < len && src[i] == '*') i += 1
                            continue
                        }
                    } else {
                        if (checkedUndCloser == 0) checkedUndCloser = if (HAS_CLOSER_UND_RE.containsMatchIn(src)) 1 else -1
                        if (checkedUndCloser == -1) {
                            while (i < len && src[i] == '_') i += 1
                            continue
                        }
                    }
                }

                var runEnd = i + 1
                while (runEnd < len && src[runEnd].code == c) runEnd += 1
                val count = runEnd - i
                val prevCode = if (i > 0) src[i - 1].code else 0
                val nextCode = if (runEnd < len) src[runEnd].code else 0
                val beforeIsWs = prevCode == 0 || isWsChar(prevCode)
                val afterIsWs = nextCode == 0 || isWsChar(nextCode)
                val beforeIsPunct = prevCode != 0 && !beforeIsWs && isPunctCode(prevCode)
                val afterIsPunct = nextCode != 0 && !afterIsWs && isPunctCode(nextCode)
                val leftFlanking = !afterIsWs && (!afterIsPunct || beforeIsWs || beforeIsPunct)
                val rightFlanking = !beforeIsWs && (!beforeIsPunct || afterIsWs || afterIsPunct)

                val canOpen = if (c == 95) leftFlanking && (!rightFlanking || beforeIsPunct) else leftFlanking
                val canClose = if (c == 95) rightFlanking && (!leftFlanking || afterIsPunct) else rightFlanking

                if (segs == null && canOpen && !canClose && (count == 1 || count == 2)) {
                    var j = runEnd
                    var simple = true
                    var closeStart = -1
                    var closeEnd = -1
                    while (j < len) {
                        val cj = src[j].code
                        if (cj == c) {
                            var ce = j + 1
                            while (ce < len && src[ce].code == c) ce += 1
                            if (ce - j == count) {
                                val pC = src[j - 1].code
                                val nC = if (ce < len) src[ce].code else 0
                                val pWs = isWsChar(pC)
                                val nWs = nC == 0 || isWsChar(nC)
                                val pPunct = !pWs && isPunctCode(pC)
                                val nPunct = nC != 0 && !nWs && isPunctCode(nC)
                                val rFlank = !pWs && (!pPunct || nWs || nPunct)
                                val lFlank = !nWs && (!nPunct || pWs || pPunct)
                                val validClose = if (c == 95) rFlank && (!lFlank || nPunct) else rFlank
                                if (validClose && !lFlank) {
                                    closeStart = j
                                    closeEnd = ce
                                    break
                                }
                            }
                            simple = false
                            break
                        }
                        if (cj < 128 && (INLINE_TRIGGER[cj] || cj == 58 || cj == 119 || cj == 87 || cj == 64)) {
                            simple = false
                            break
                        }
                        j += 1
                    }
                    if (simple && closeStart > runEnd) {
                        flushText(i)
                        val inner = src.substring(runEnd, closeStart)
                        if (count == 2) out.append("<strong>").append(inner).append("</strong>")
                        else out.append("<em>").append(inner).append("</em>")
                        if (extractPlain) plainOut?.append(inner)
                        i = closeEnd
                        textStart = i
                        continue
                    }
                }

                if (canOpen || canClose) {
                    flushText(i)
                    ensureDelimMode()
                    if (canClose) hasAnyCloser = true
                    val segList = segs!!
                    val segIdx = segList.size
                    val delimSlice = src.substring(i, runEnd)
                    segList.add(delimSlice)
                    val plainIdx = plainParts?.let {
                        val idx = it.size
                        it.add(delimSlice)
                        idx
                    } ?: -1
                    dSegIdx!!.add(segIdx)
                    dPlainIdx!!.add(plainIdx)
                    dChar!!.add(c)
                    dOrig!!.add(count)
                    dCount!!.add(count)
                    dFlags!!.add((if (canOpen) 1 else 0) or (if (canClose) 2 else 0))
                    dOpenTags!!.add("")
                    dCloseTags!!.add("")
                    textStart = runEnd
                }
                i = runEnd
                continue
            }
            i += 1
        }

        if (segs == null && textStart == 0) {
            val html = if (plainSegDirty) escapeMarkdownText(src) else src
            return InlineRenderResult(html, if (extractPlain) src else "")
        }

        flushText(len)

        val segList = segs ?: return InlineRenderResult(out.toString(), plainOut?.toString() ?: "")
        val segIndices = dSegIdx!!
        val plainIndices = dPlainIdx!!
        val chars = dChar!!
        val origs = dOrig!!
        val counts = dCount!!
        val flags = dFlags!!
        val openTags = dOpenTags!!
        val closeTags = dCloseTags!!
        val numDelims = segIndices.size

        if (hasAnyCloser && numDelims >= 2) {
            val openersBottom = IntArray(12) { -1 }
            val dPrev = IntArray(numDelims) { it - 1 }
            val dNext = IntArray(numDelims) { if (it + 1 < numDelims) it + 1 else -1 }

            fun unlinkDelim(idx: Int) {
                val p = dPrev[idx]
                val n = dNext[idx]
                if (p != -1) dNext[p] = n
                if (n != -1) dPrev[n] = p
                dPrev[idx] = -1
                dNext[idx] = -1
            }

            for (ci in 0 until numDelims) {
                val cFlags = flags[ci]
                if ((cFlags and 2) == 0 || counts[ci] == 0) continue

                val cChar = chars[ci]
                val cOrig = origs[ci]
                val cCanOpen = (cFlags and 1) != 0
                val bucket = (if (cChar == 42) 0 else 6) + (if (cCanOpen) 3 else 0) + (cOrig % 3)
                val bottom = openersBottom[bucket]

                var matchedAny = false
                while (counts[ci] > 0) {
                    var oi = dPrev[ci]
                    var found = -1
                    while (oi > bottom) {
                        if (counts[oi] > 0 && (flags[oi] and 1) != 0 && chars[oi] == cChar) {
                            val oCanClose = (flags[oi] and 2) != 0
                            val ruleOfThreeBlocks =
                                (oCanClose || cCanOpen) &&
                                    (cOrig % 3 != 0) &&
                                    ((origs[oi] + cOrig) % 3 == 0)
                            if (!ruleOfThreeBlocks) {
                                found = oi
                                break
                            }
                        }
                        oi = dPrev[oi]
                    }

                    if (found == -1) {
                        if (!matchedAny) {
                            openersBottom[bucket] = ci - 1
                            if (!cCanOpen) {
                                flags[ci] = flags[ci] and 2.inv()
                                unlinkDelim(ci)
                            }
                        }
                        break
                    }

                    matchedAny = true
                    val use = if (counts[found] >= 2 && counts[ci] >= 2) 2 else 1
                    counts[found] = counts[found] - use
                    counts[ci] = counts[ci] - use
                    if (use == 2) {
                        openTags[found] = "<strong>${openTags[found]}"
                        closeTags[ci] = "${closeTags[ci]}</strong>"
                    } else {
                        openTags[found] = "<em>${openTags[found]}"
                        closeTags[ci] = "${closeTags[ci]}</em>"
                    }

                    var mid = dNext[found]
                    while (mid != -1 && mid < ci) {
                        val nextMid = dNext[mid]
                        flags[mid] = flags[mid] and 1.inv()
                        dPrev[mid] = -1
                        dNext[mid] = -1
                        mid = nextMid
                    }
                    dNext[found] = ci
                    dPrev[ci] = found

                    if (counts[found] == 0) unlinkDelim(found)
                    if (counts[ci] == 0) {
                        unlinkDelim(ci)
                        break
                    }
                }
            }

            for (d in 0 until numDelims) {
                if (openTags[d].isNotEmpty() || closeTags[d].isNotEmpty()) {
                    val cnt = counts[d]
                    val rem = if (cnt > 0) (if (chars[d] == 42) "*" else "_").repeat(cnt) else ""
                    segList[segIndices[d]] = "${closeTags[d]}$rem${openTags[d]}"
                    plainParts?.set(plainIndices[d], rem)
                }
            }
        }

        val html = if (segList.size == 1) segList[0] else segList.joinToString("")
        val plain = if (extractPlain) {
            val pp = plainParts!!
            if (pp.size == 1) pp[0] else pp.joinToString("")
        } else ""
        return InlineRenderResult(html, plain)
    }

    // --- Block-level helpers ---

    private data class FenceOpen(val ch: Int, val fenceLen: Int, val info: String)
    private data class ListMarker(val ordered: Boolean, val marker: Int, val start: Int, val contentStart: Int)
    private data class ListItemEntry(val indent: Int, val ordered: Boolean, val marker: Int, val start: Int, val text: String)
    private data class ListStackEntry(val indent: Int, val tag: String, val ordered: Boolean, val marker: Int)

    private fun isValidRefDefDestinationRest(rest: String): Boolean {
        val trimmed = rest.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed[0] == '<') {
            val gt = trimmed.indexOf('>')
            if (gt == -1) return false
            val after = trimmed.substring(gt + 1).trim()
            if (after.isEmpty()) return true
            val fc = after[0]
            return fc == '"' || fc == '\'' || fc == '('
        }
        var i = 0
        while (i < trimmed.length && !isSpaceOrTab(trimmed[i].code)) i += 1
        if (i == trimmed.length) return true
        val after = trimmed.substring(i).trim()
        if (after.isEmpty()) return true
        val fc = after[0]
        return fc == '"' || fc == '\'' || fc == '('
    }

    fun hasReferenceLinkDefs(src: String): Boolean {
        if (!src.contains("]:")) return false
        val normalized = if (src.contains('\r')) {
            src.replace("\r\n", "\n").replace('\r', '\n')
        } else {
            src
        }
        val len = normalized.length
        var pos = 0
        var inFence: FenceOpen? = null
        while (pos < len) {
            var lineEnd = normalized.indexOf('\n', pos)
            if (lineEnd == -1) lineEnd = len
            var p = pos
            var spaces = 0
            while (p < lineEnd && normalized[p] == ' ' && spaces < 4) {
                p += 1
                spaces += 1
            }
            if (inFence != null) {
                if (spaces < 4 && isFenceClose(normalized, p, lineEnd, inFence.ch, inFence.fenceLen)) {
                    inFence = null
                }
                pos = if (lineEnd < len) lineEnd + 1 else len
                continue
            }
            if (spaces < 4 && p < lineEnd) {
                val ch = normalized[p].code
                if (ch == 96 || ch == 126) {
                    val fence = isFenceOpen(normalized, p, lineEnd)
                    if (fence != null) {
                        inFence = fence
                        pos = if (lineEnd < len) lineEnd + 1 else len
                        continue
                    }
                }
                if (ch == 91) {
                    val sep = normalized.indexOf("]:", p + 1)
                    if (sep != -1 && sep < lineEnd) {
                        if (sep > p + 1 && normalized.substring(p + 1, sep).isNotBlank()) {
                            val rest = normalized.substring(sep + 2, lineEnd)
                            if (isValidRefDefDestinationRest(rest)) {
                                if (rest.trim().isNotEmpty()) return true
                                val nextStart = if (lineEnd < len) lineEnd + 1 else len
                                if (nextStart < len) {
                                    var nextEnd = normalized.indexOf('\n', nextStart)
                                    if (nextEnd == -1) nextEnd = len
                                    val nextLine = normalized.substring(nextStart, nextEnd).trim()
                                    if (nextLine.isNotEmpty() && isValidRefDefDestinationRest(nextLine)) return true
                                }
                            }
                        }
                    }
                }
            }
            pos = if (lineEnd < len) lineEnd + 1 else len
        }
        return false
    }

    private fun isThematicBreakLine(src: String, p: Int, lineEnd: Int): Boolean {
        val ch = src[p].code
        if (ch != 45 && ch != 42 && ch != 95) return false
        var count = 0
        for (i in p until lineEnd) {
            val c = src[i].code
            if (c == ch) count += 1
            else if (c != 32 && c != 9) return false
        }
        return count >= 3
    }

    private fun getSetextHeadingDepth(src: String, p: Int, lineEnd: Int): Int {
        val ch = src[p].code
        if (ch != 61 && ch != 45) return 0
        var i = p
        while (i < lineEnd && src[i].code == ch) i += 1
        while (i < lineEnd && isSpaceOrTab(src[i].code)) i += 1
        if (i != lineEnd) return 0
        return if (ch == 61) 1 else 2
    }

    private fun isFenceOpen(src: String, p: Int, lineEnd: Int): FenceOpen? {
        val ch = src[p].code
        if (ch != 96 && ch != 126) return null
        var i = p
        while (i < lineEnd && src[i].code == ch) i += 1
        val fenceLen = i - p
        if (fenceLen < 3) return null
        val info = src.substring(i, lineEnd).trim()
        if (ch == 96 && info.contains('`')) return null
        return FenceOpen(ch, fenceLen, info)
    }

    private fun isFenceClose(src: String, p: Int, lineEnd: Int, ch: Int, minLen: Int): Boolean {
        var i = p
        while (i < lineEnd && src[i].code == ch) i += 1
        if (i - p < minLen) return false
        while (i < lineEnd && isSpaceOrTab(src[i].code)) i += 1
        return i == lineEnd
    }

    private fun parseListMarker(src: String, p: Int, lineEnd: Int): ListMarker? {
        if (p >= lineEnd) return null
        val c = src[p].code
        if (c == 45 || c == 42 || c == 43) {
            if (p + 1 == lineEnd || isSpaceOrTab(src[p + 1].code)) {
                var contentStart = p + 1
                if (contentStart < lineEnd && isSpaceOrTab(src[contentStart].code)) contentStart += 1
                return ListMarker(false, c, 1, contentStart)
            }
            return null
        }
        if (c in 48..57) {
            var i = p
            while (i < lineEnd && i - p < 9) {
                val d = src[i].code
                if (d in 48..57) i += 1 else break
            }
            if (i < lineEnd && (src[i] == '.' || src[i] == ')')) {
                val sep = src[i].code
                if (i + 1 == lineEnd || isSpaceOrTab(src[i + 1].code)) {
                    val start = src.substring(p, i).toIntOrNull() ?: return null
                    var contentStart = i + 1
                    if (contentStart < lineEnd && isSpaceOrTab(src[contentStart].code)) contentStart += 1
                    return ListMarker(true, sep, start, contentStart)
                }
            }
        }
        return null
    }

    private fun splitTableRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|")) {
            var bs = 0
            var b = s.length - 2
            while (b >= 0 && s[b] == '\\') {
                bs += 1
                b -= 1
            }
            if ((bs and 1) == 0) s = s.substring(0, s.length - 1)
        }
        val cells = ArrayList<String>()
        var start = 0
        var hasEscapedPipe = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                if (s[i + 1] == '|') hasEscapedPipe = true
                i += 2
                continue
            }
            if (c == '|') {
                val cell = s.substring(start, i).trim()
                cells.add(if (hasEscapedPipe) cell.replace("\\|", "|") else cell)
                start = i + 1
                hasEscapedPipe = false
            }
            i += 1
        }
        val lastCell = s.substring(start).trim()
        cells.add(if (hasEscapedPipe) lastCell.replace("\\|", "|") else lastCell)
        return cells
    }

    private fun parseTableDelimiterRow(line: String): List<String?>? {
        if (!line.contains('-') || (!line.contains('|') && !TABLE_DELIM_CELL_RE.matches(line.trim()))) return null
        val cells = splitTableRow(line)
        if (cells.isEmpty()) return null
        val aligns = ArrayList<String?>(cells.size)
        for (cell in cells) {
            if (!TABLE_DELIM_CELL_RE.matches(cell)) return null
            val left = cell[0] == ':'
            val right = cell[cell.length - 1] == ':'
            aligns.add(
                when {
                    left && right -> "center"
                    right -> "right"
                    left -> "left"
                    else -> null
                }
            )
        }
        return aligns
    }

    private val HTML_BLOCK_TYPE1_TAGS: Set<String> = setOf("pre", "script", "style", "textarea")
    private val HTML_BLOCK_TYPE6_TAGS: Set<String> = setOf(
        "address", "article", "aside", "base", "basefont", "blockquote", "body", "caption",
        "center", "col", "colgroup", "dd", "details", "dialog", "dir", "div", "dl", "dt",
        "fieldset", "figcaption", "figure", "footer", "form", "frame", "frameset",
        "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hr", "html", "iframe",
        "legend", "li", "link", "main", "menu", "menuitem", "nav", "noframes", "ol",
        "optgroup", "option", "p", "param", "search", "section", "summary", "table",
        "tbody", "td", "tfoot", "th", "thead", "title", "tr", "track", "ul"
    )

    private fun getHtmlBlockType(src: String, p: Int, lineEnd: Int): Int {
        if (p + 1 >= lineEnd || src[p] != '<') return 0
        val next = src[p + 1]
        if (next == '?') return 3 // Type 3: <? ... ?>
        if (next == '!') {
            if (p + 3 < lineEnd && src[p + 2] == '-' && src[p + 3] == '-') return 2 // Type 2: <!-- ... -->
            if (p + 8 < lineEnd && src.startsWith("<![CDATA[", p)) return 5 // Type 5: <![CDATA[ ... ]]>
            if (p + 2 < lineEnd && isAsciiLetter(src[p + 2].code)) return 4 // Type 4: <!LETTER ... >
            return 0
        }
        val isClosing = next == '/'
        val nameStart = if (isClosing) p + 2 else p + 1
        if (nameStart >= lineEnd || !isAsciiLetter(src[nameStart].code)) return 0
        var nameEnd = nameStart + 1
        while (nameEnd < lineEnd && isTagNameChar(src[nameEnd].code)) nameEnd += 1
        val tagName = src.substring(nameStart, nameEnd).lowercase()
        val atEnd = nameEnd == lineEnd
        val delimOkType1 = atEnd || isSpaceOrTab(src[nameEnd].code) || src[nameEnd] == '>'
        if (!isClosing && delimOkType1 && tagName in HTML_BLOCK_TYPE1_TAGS) return 1
        val closeGt = src.indexOf('>', p + 1)
        return if (closeGt != -1 && closeGt < lineEnd) 6 else 0
    }

    private fun lineClosesHtmlBlock(line: String, type: Int): Boolean = when (type) {
        1 -> line.contains("</pre>", ignoreCase = true) ||
            line.contains("</script>", ignoreCase = true) ||
            line.contains("</style>", ignoreCase = true) ||
            line.contains("</textarea>", ignoreCase = true)
        2 -> line.contains("-->")
        3 -> line.contains("?>")
        4 -> line.contains(">")
        5 -> line.contains("]]>")
        else -> false
    }

    private fun isHtmlBlockInterruptLine(src: String, p: Int, lineEnd: Int): Boolean {
        if (p + 1 >= lineEnd || src[p] != '<') return false
        val next = src[p + 1]
        if (next == '?') return true // Type 3: <?
        if (next == '!') {
            if (p + 3 < lineEnd && src[p + 2] == '-' && src[p + 3] == '-') return true // Type 2: <!--
            if (p + 8 < lineEnd && src.startsWith("<![CDATA[", p)) return true // Type 5: <![CDATA[
            if (p + 2 < lineEnd && isAsciiLetter(src[p + 2].code)) return true // Type 4: <!LETTER
            return false
        }
        val isClosing = next == '/'
        var nameStart = if (isClosing) p + 2 else p + 1
        if (nameStart >= lineEnd || !isAsciiLetter(src[nameStart].code)) return false
        var nameEnd = nameStart + 1
        while (nameEnd < lineEnd && isTagNameChar(src[nameEnd].code)) nameEnd += 1
        val tagName = src.substring(nameStart, nameEnd).lowercase()
        val atEnd = nameEnd == lineEnd
        val delimOkType1 = atEnd || isSpaceOrTab(src[nameEnd].code) || src[nameEnd] == '>'
        if (!isClosing && delimOkType1 && tagName in HTML_BLOCK_TYPE1_TAGS) return true
        val delimOkType6 = delimOkType1 || (src[nameEnd] == '/' && nameEnd + 1 < lineEnd && src[nameEnd + 1] == '>')
        return delimOkType6 && tagName in HTML_BLOCK_TYPE6_TAGS
    }

    private fun isBlockStartLine(src: String, lineStart: Int, lineEnd: Int): Boolean {
        var p = lineStart
        var spaces = 0
        while (p < lineEnd && src[p] == ' ' && spaces < 4) {
            p += 1
            spaces += 1
        }
        if (p >= lineEnd || spaces >= 4) return false
        val ch = src[p].code
        if (ch == 35) {
            var h = p
            while (h < lineEnd && h - p < 6 && src[h] == '#') h += 1
            if (h == lineEnd || isSpaceOrTab(src[h].code)) return true
        }
        if (ch == 62) return true
        if (ch == 60 && isHtmlBlockInterruptLine(src, p, lineEnd)) return true
        if (isFenceOpen(src, p, lineEnd) != null) return true
        if (isThematicBreakLine(src, p, lineEnd)) return true
        val lm = parseListMarker(src, p, lineEnd)
        if (lm != null && (!lm.ordered || lm.start == 1)) return true
        return false
    }

    class BlockScanner(rawText: String, private val smartHeadings: Boolean = true) {
        private val normalized: String = if (rawText.contains('\r')) {
            rawText.replace("\r\n", "\n").replace('\r', '\n')
        } else {
            rawText
        }
        private val len: Int = normalized.length
        private val allocator = HeadingIdAllocator()
        private var pos: Int = 0
        private var currentLine: Int = 0

        val isDone: Boolean get() = pos >= len

        private fun findLineEnd(from: Int): Int {
            val nl = normalized.indexOf('\n', from)
            return if (nl == -1) len else nl
        }

        private fun nextBlockHtml(): String? {
            while (pos < len) {
                val lineStart = pos
                val lineEnd = findLineEnd(pos)
                var p = lineStart
                var indent = 0
                while (p < lineEnd && normalized[p] == ' ') {
                    p += 1
                    indent += 1
                }
                if (p == lineEnd) {
                    pos = if (lineEnd < len) lineEnd + 1 else len
                    currentLine += 1
                    continue
                }
                var nonWs = p
                while (nonWs < lineEnd && isSpaceOrTab(normalized[nonWs].code)) nonWs += 1
                if (nonWs == lineEnd) {
                    pos = if (lineEnd < len) lineEnd + 1 else len
                    currentLine += 1
                    continue
                }

                // Indented code block (4+ spaces or leading tab)
                if (indent >= 4 || normalized[p] == '\t') {
                    val blockStart = lineStart
                    val blockLine = currentLine
                    var scanPos = if (lineEnd < len) lineEnd + 1 else len
                    var scanLines = 1
                    while (scanPos < len) {
                        val nextEnd = findLineEnd(scanPos)
                        var sp = scanPos
                        var spCount = 0
                        while (sp < nextEnd && normalized[sp] == ' ' && spCount < 4) {
                            sp += 1
                            spCount += 1
                        }
                        val isBlank = sp == nextEnd || normalized.substring(sp, nextEnd).trim().isEmpty()
                        if (spCount >= 4 || (sp < nextEnd && normalized[sp] == '\t') || isBlank) {
                            scanPos = if (nextEnd < len) nextEnd + 1 else len
                            scanLines += 1
                        } else {
                            break
                        }
                    }
                    val blockSrc = normalized.substring(blockStart, scanPos)
                    pos = scanPos
                    currentLine += scanLines
                    return JetBrainsMarkdownFallback.renderBlock(blockSrc, blockLine, allocator, smartHeadings = false)
                }

                val ch = normalized[p].code

                // 1. ATX Heading
                if (ch == 35) {
                    var h = p
                    while (h < lineEnd && h - p < 6 && normalized[h] == '#') h += 1
                    if (h == lineEnd || isSpaceOrTab(normalized[h].code)) {
                        val depth = h - p
                        var contentStart = h
                        while (contentStart < lineEnd && isSpaceOrTab(normalized[contentStart].code)) contentStart += 1
                        var contentEnd = lineEnd
                        while (contentEnd > contentStart && isSpaceOrTab(normalized[contentEnd - 1].code)) contentEnd -= 1
                        var hashEnd = contentEnd
                        while (hashEnd > contentStart && normalized[hashEnd - 1] == '#') hashEnd -= 1
                        if (hashEnd < contentEnd && (hashEnd == contentStart || isSpaceOrTab(normalized[hashEnd - 1].code))) {
                            contentEnd = hashEnd
                            while (contentEnd > contentStart && isSpaceOrTab(normalized[contentEnd - 1].code)) contentEnd -= 1
                        }
                        val headingText = normalized.substring(contentStart, contentEnd)
                        val inline = parseInlineFast(headingText, extractPlain = true)
                        val id = allocator.allocate(inline.plain, currentLine)
                        pos = if (lineEnd < len) lineEnd + 1 else len
                        currentLine += 1
                        return "<h$depth id=\"$id\">${inline.html}</h$depth>\n"
                    }
                }

                // 2. Fenced Code Block
                if (ch == 96 || ch == 126) {
                    val fence = isFenceOpen(normalized, p, lineEnd)
                    if (fence != null) {
                        pos = if (lineEnd < len) lineEnd + 1 else len
                        currentLine += 1
                        val codeLines = ArrayList<String>()
                        while (pos < len) {
                            val cLineStart = pos
                            val cLineEnd = findLineEnd(pos)
                            var cp = cLineStart
                            var cIndent = 0
                            while (cp < cLineEnd && normalized[cp] == ' ' && cIndent < 4) {
                                cp += 1
                                cIndent += 1
                            }
                            if (cIndent < 4 && isFenceClose(normalized, cp, cLineEnd, fence.ch, fence.fenceLen)) {
                                pos = if (cLineEnd < len) cLineEnd + 1 else len
                                currentLine += 1
                                break
                            }
                            var strip = 0
                            while (strip < indent && cLineStart + strip < cLineEnd && normalized[cLineStart + strip] == ' ') {
                                strip += 1
                            }
                            codeLines.add(normalized.substring(cLineStart + strip, cLineEnd))
                            pos = if (cLineEnd < len) cLineEnd + 1 else len
                            currentLine += 1
                        }
                        val codeBody = if (codeLines.isNotEmpty()) "${codeLines.joinToString("\n")}\n" else ""
                        val langToken = fence.info.takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
                        val classAttr = if (langToken.isNotEmpty()) " class=\"language-${escapeCodeHtml(langToken)}\"" else ""
                        return "<pre><code$classAttr>${escapeCodeHtml(codeBody)}</code></pre>\n"
                    }
                }

                // 3. Thematic Break
                if ((ch == 45 || ch == 42 || ch == 95) && isThematicBreakLine(normalized, p, lineEnd)) {
                    pos = if (lineEnd < len) lineEnd + 1 else len
                    currentLine += 1
                    return "<hr>\n"
                }

                // 4. Blockquote
                if (ch == 62) {
                    val blockStart = lineStart
                    val blockLine = currentLine
                    val innerLines = ArrayList<String>()
                    var needsFallback = false
                    var scanPos = lineStart
                    var scanLines = 0
                    while (scanPos < len) {
                        val bEnd = findLineEnd(scanPos)
                        var bp = scanPos
                        var bSpaces = 0
                        while (bp < bEnd && normalized[bp] == ' ' && bSpaces < 4) {
                            bp += 1
                            bSpaces += 1
                        }
                        if (bp == bEnd) break
                        if (bSpaces < 4 && normalized[bp] == '>') {
                            var contentStart = bp + 1
                            if (contentStart < bEnd && normalized[contentStart] == ' ') contentStart += 1
                            val innerLine = normalized.substring(contentStart, bEnd)
                            if (!needsFallback && innerLine.isNotEmpty()) {
                                var leadSpaces = 0
                                while (leadSpaces < innerLine.length && innerLine[leadSpaces] == ' ') leadSpaces += 1
                                if (leadSpaces >= 4 || (leadSpaces < innerLine.length && innerLine[leadSpaces] == '\t')) {
                                    needsFallback = true
                                } else if (leadSpaces < innerLine.length) {
                                    val c0 = innerLine[leadSpaces].code
                                    if (c0 == 62 || c0 == 35 || c0 == 96 || c0 == 126 || c0 == 60 ||
                                        isThematicBreakLine(innerLine, leadSpaces, innerLine.length) ||
                                        getSetextHeadingDepth(innerLine, leadSpaces, innerLine.length) > 0 ||
                                        innerLine.contains('|') ||
                                        parseListMarker(innerLine, leadSpaces, innerLine.length) != null
                                    ) {
                                        needsFallback = true
                                    }
                                }
                            }
                            if (innerLine.trim().isEmpty()) needsFallback = true
                            innerLines.add(innerLine)
                            scanPos = if (bEnd < len) bEnd + 1 else len
                            scanLines += 1
                            continue
                        }
                        if (!isBlockStartLine(normalized, scanPos, bEnd)) {
                            innerLines.add(normalized.substring(bp, bEnd))
                            scanPos = if (bEnd < len) bEnd + 1 else len
                            scanLines += 1
                            continue
                        }
                        break
                    }
                    pos = scanPos
                    currentLine += scanLines
                    if (needsFallback) {
                        return JetBrainsMarkdownFallback.renderBlock(
                            normalized.substring(blockStart, scanPos),
                            blockLine,
                            allocator,
                            smartHeadings = false
                        )
                    }
                    return "<blockquote>\n<p>${parseInlineFast(innerLines.joinToString("\n")).html}</p>\n</blockquote>\n"
                }

                // 5. Lists (unordered/ordered, nested tight lists, task lists)
                val listMarker = parseListMarker(normalized, p, lineEnd)
                if (listMarker != null) {
                    val blockStart = lineStart
                    val blockLine = currentLine
                    val rootIndent = indent
                    var lastContentIndent = listMarker.contentStart - lineStart
                    val items = ArrayList<ListItemEntry>()
                    var scanPos = lineStart
                    var scanLines = 0
                    var complexList = false
                    var hasNested = false

                    while (scanPos < len) {
                        val lEnd = findLineEnd(scanPos)
                        var lp = scanPos
                        var lIndent = 0
                        while (lp < lEnd && normalized[lp] == ' ') {
                            lp += 1
                            lIndent += 1
                        }
                        if (lp == lEnd) {
                            var peek = if (lEnd < len) lEnd + 1 else len
                            while (peek < len) {
                                val pEnd = findLineEnd(peek)
                                var pp = peek
                                while (pp < pEnd && isSpaceOrTab(normalized[pp].code)) pp += 1
                                if (pp < pEnd) break
                                peek = if (pEnd < len) pEnd + 1 else len
                            }
                            if (peek < len) {
                                val pEnd = findLineEnd(peek)
                                var pp = peek
                                var pIndent = 0
                                while (pp < pEnd && normalized[pp] == ' ') {
                                    pp += 1
                                    pIndent += 1
                                }
                                val nextMarker = if (pIndent < 4) parseListMarker(normalized, pp, pEnd) else null
                                if (pIndent >= 2 || (nextMarker != null && nextMarker.ordered == listMarker.ordered && nextMarker.marker == listMarker.marker)) {
                                    complexList = true
                                    scanPos = if (lEnd < len) lEnd + 1 else len
                                    scanLines += 1
                                    continue
                                }
                            }
                            break
                        }

                        val curMarker = parseListMarker(normalized, lp, lEnd)
                        if (lIndent >= rootIndent + 2) {
                            if (curMarker != null && lIndent < lastContentIndent + 4 && !isThematicBreakLine(normalized, lp, lEnd)) {
                                hasNested = true
                                lastContentIndent = curMarker.contentStart - scanPos
                                if (!complexList) {
                                    items.add(
                                        ListItemEntry(
                                            lIndent, curMarker.ordered, curMarker.marker,
                                            curMarker.start, normalized.substring(curMarker.contentStart, lEnd)
                                        )
                                    )
                                }
                                scanPos = if (lEnd < len) lEnd + 1 else len
                                scanLines += 1
                                continue
                            }
                            complexList = true
                            scanPos = if (lEnd < len) lEnd + 1 else len
                            scanLines += 1
                            continue
                        }

                        if (curMarker != null && curMarker.ordered == listMarker.ordered && curMarker.marker == listMarker.marker) {
                            if (isThematicBreakLine(normalized, lp, lEnd)) break
                            lastContentIndent = curMarker.contentStart - scanPos
                            if (!complexList) {
                                items.add(
                                    ListItemEntry(
                                        lIndent, curMarker.ordered, curMarker.marker,
                                        curMarker.start, normalized.substring(curMarker.contentStart, lEnd)
                                    )
                                )
                            }
                            scanPos = if (lEnd < len) lEnd + 1 else len
                            scanLines += 1
                            continue
                        }

                        if (curMarker != null || isBlockStartLine(normalized, scanPos, lEnd)) break
                        complexList = true
                        scanPos = if (lEnd < len) lEnd + 1 else len
                        scanLines += 1
                    }

                    pos = scanPos
                    currentLine += scanLines

                    if (complexList) {
                        return JetBrainsMarkdownFallback.renderBlock(
                            normalized.substring(blockStart, scanPos),
                            blockLine,
                            allocator,
                            smartHeadings = false
                        )
                    }

                    fun renderItemBody(itemText: String): String {
                        if (itemText.length >= 4 &&
                            itemText[0] == '[' &&
                            itemText[2] == ']' &&
                            itemText[3] == ' ' &&
                            (itemText[1] == ' ' || itemText[1] == 'x' || itemText[1] == 'X')
                        ) {
                            val checked = itemText[1] != ' '
                            val checkbox = if (checked) {
                                "<input checked=\"\" disabled=\"\" type=\"checkbox\"> "
                            } else {
                                "<input disabled=\"\" type=\"checkbox\"> "
                            }
                            return "$checkbox${parseInlineFast(itemText.substring(4)).html}"
                        }
                        return parseInlineFast(itemText).html
                    }

                    if (!hasNested) {
                        val tag = if (listMarker.ordered) "ol" else "ul"
                        val startAttr = if (listMarker.ordered && listMarker.start != 1) " start=\"${listMarker.start}\"" else ""
                        val sb = StringBuilder("<$tag$startAttr>")
                        for (item in items) {
                            sb.append("<li>").append(renderItemBody(item.text)).append("</li>")
                        }
                        sb.append("</$tag>\n")
                        return sb.toString()
                    }

                    val rootTag = if (listMarker.ordered) "ol" else "ul"
                    val rootStart = if (listMarker.ordered && listMarker.start != 1) " start=\"${listMarker.start}\"" else ""
                    val stack = ArrayList<ListStackEntry>()
                    stack.add(ListStackEntry(items[0].indent, rootTag, listMarker.ordered, listMarker.marker))
                    val sb = StringBuilder("<$rootTag$rootStart><li>${renderItemBody(items[0].text)}")
                    for (idx in 1 until items.size) {
                        val item = items[idx]
                        val top = stack[stack.lastIndex]
                        if (item.indent > top.indent) {
                            val childTag = if (item.ordered) "ol" else "ul"
                            val childStart = if (item.ordered && item.start != 1) " start=\"${item.start}\"" else ""
                            stack.add(ListStackEntry(item.indent, childTag, item.ordered, item.marker))
                            sb.append("<$childTag$childStart><li>").append(renderItemBody(item.text))
                        } else {
                            while (stack.size > 1 && item.indent < stack[stack.lastIndex].indent) {
                                val closed = stack.removeAt(stack.lastIndex)
                                sb.append("</li></${closed.tag}>\n")
                            }
                            val cur = stack[stack.lastIndex]
                            if (cur.ordered != item.ordered || cur.marker != item.marker) {
                                val closed = stack.removeAt(stack.lastIndex)
                                val nextTag = if (item.ordered) "ol" else "ul"
                                val nextStart = if (item.ordered && item.start != 1) " start=\"${item.start}\"" else ""
                                stack.add(ListStackEntry(item.indent, nextTag, item.ordered, item.marker))
                                sb.append("</li></${closed.tag}>\n<$nextTag$nextStart><li>").append(renderItemBody(item.text))
                            } else {
                                sb.append("</li><li>").append(renderItemBody(item.text))
                            }
                        }
                    }
                    while (stack.isNotEmpty()) {
                        val closed = stack.removeAt(stack.lastIndex)
                        sb.append("</li></${closed.tag}>\n")
                    }
                    return sb.toString()
                }

                // 6. Raw HTML block
                if (ch == 60 && p + 1 < lineEnd) {
                    val htmlBlockType = getHtmlBlockType(normalized, p, lineEnd)
                    if (htmlBlockType > 0) {
                        val blockStart = lineStart
                        val blockLine = currentLine
                        var scanPos = if (lineEnd < len) lineEnd + 1 else len
                        var scanLines = 1
                        if (htmlBlockType in 1..5) {
                            if (!lineClosesHtmlBlock(normalized.substring(p, lineEnd), htmlBlockType)) {
                                while (scanPos < len) {
                                    val nEnd = findLineEnd(scanPos)
                                    val curLine = normalized.substring(scanPos, nEnd)
                                    scanPos = if (nEnd < len) nEnd + 1 else len
                                    scanLines += 1
                                    if (lineClosesHtmlBlock(curLine, htmlBlockType)) break
                                }
                            }
                        } else {
                            while (scanPos < len) {
                                val nEnd = findLineEnd(scanPos)
                                if (normalized.substring(scanPos, nEnd).trim().isEmpty()) break
                                scanPos = if (nEnd < len) nEnd + 1 else len
                                scanLines += 1
                            }
                        }
                        pos = scanPos
                        currentLine += scanLines
                        return JetBrainsMarkdownFallback.renderBlock(
                            normalized.substring(blockStart, scanPos),
                            blockLine,
                            allocator,
                            smartHeadings = false
                        )
                    }
                }

                // 7. GFM Table
                val firstLine = normalized.substring(p, lineEnd)
                if (firstLine.contains('|') && lineEnd < len) {
                    val nextStart = lineEnd + 1
                    val nextEnd = findLineEnd(nextStart)
                    var np = nextStart
                    var nSpaces = 0
                    while (np < nextEnd && normalized[np] == ' ' && nSpaces < 4) {
                        np += 1
                        nSpaces += 1
                    }
                    if (nSpaces < 4 && np < nextEnd) {
                        val aligns = parseTableDelimiterRow(normalized.substring(np, nextEnd))
                        if (aligns != null) {
                            val headerCells = splitTableRow(firstLine)
                            if (headerCells.size == aligns.size) {
                                val headerSb = StringBuilder("<tr>\n")
                                for (c in headerCells.indices) {
                                    val alignAttr = aligns[c]?.let { " align=\"$it\"" }.orEmpty()
                                    headerSb.append("<th").append(alignAttr).append('>')
                                        .append(parseInlineFast(headerCells[c]).html).append("</th>\n")
                                }
                                headerSb.append("</tr>\n")

                                var scanPos = if (nextEnd < len) nextEnd + 1 else len
                                var scanLines = 2
                                val bodySb = StringBuilder()
                                while (scanPos < len) {
                                    val rEnd = findLineEnd(scanPos)
                                    val rLine = normalized.substring(scanPos, rEnd)
                                    if (rLine.trim().isEmpty() || !rLine.contains('|') || isBlockStartLine(normalized, scanPos, rEnd)) {
                                        break
                                    }
                                    val rowCells = splitTableRow(rLine)
                                    bodySb.append("<tr>\n")
                                    for (c in aligns.indices) {
                                        val alignAttr = aligns[c]?.let { " align=\"$it\"" }.orEmpty()
                                        val cellVal = if (c < rowCells.size) rowCells[c] else ""
                                        bodySb.append("<td").append(alignAttr).append('>')
                                            .append(parseInlineFast(cellVal).html).append("</td>\n")
                                    }
                                    bodySb.append("</tr>\n")
                                    scanPos = if (rEnd < len) rEnd + 1 else len
                                    scanLines += 1
                                }
                                pos = scanPos
                                currentLine += scanLines
                                val tbody = if (bodySb.isNotEmpty()) "<tbody>$bodySb</tbody>" else ""
                                return "<div class=\"table-wrap\"><table>\n<thead>\n$headerSb</thead>\n$tbody</table></div>\n"
                            }
                        }
                    }
                }

                // 8. Paragraph, Setext Heading, or Smart Heading
                val paraLine = currentLine
                var paraLines: ArrayList<String>? = null
                var scanPos = if (lineEnd < len) lineEnd + 1 else len
                var scanLines = 1
                var setextDepth = 0

                while (scanPos < len) {
                    val nEnd = findLineEnd(scanPos)
                    var np = scanPos
                    var nSpaces = 0
                    while (np < nEnd && normalized[np] == ' ' && nSpaces < 4) {
                        np += 1
                        nSpaces += 1
                    }
                    if (np == nEnd) break
                    var nNonWs = np
                    while (nNonWs < nEnd && isSpaceOrTab(normalized[nNonWs].code)) nNonWs += 1
                    if (nNonWs == nEnd) break

                    if (nSpaces < 4) {
                        val depth = getSetextHeadingDepth(normalized, np, nEnd)
                        if (depth > 0) {
                            setextDepth = depth
                            scanPos = if (nEnd < len) nEnd + 1 else len
                            scanLines += 1
                            break
                        }
                        if (isBlockStartLine(normalized, scanPos, nEnd)) break
                        if (nEnd < len) {
                            val candidateHeader = normalized.substring(np, nEnd)
                            if (candidateHeader.contains('|')) {
                                val delimStart = nEnd + 1
                                val delimEnd = findLineEnd(delimStart)
                                var dp = delimStart
                                var dSpaces = 0
                                while (dp < delimEnd && normalized[dp] == ' ' && dSpaces < 4) {
                                    dp += 1
                                    dSpaces += 1
                                }
                                if (dSpaces < 4 && dp < delimEnd) {
                                    val aligns = parseTableDelimiterRow(normalized.substring(dp, delimEnd))
                                    if (aligns != null && splitTableRow(candidateHeader).size == aligns.size) {
                                        break
                                    }
                                }
                            }
                        }
                    }
                    if (paraLines == null) {
                        paraLines = ArrayList<String>().apply { add(firstLine) }
                    }
                    paraLines.add(normalized.substring(np, nEnd))
                    scanPos = if (nEnd < len) nEnd + 1 else len
                    scanLines += 1
                }

                pos = scanPos
                currentLine += scanLines

                if (setextDepth > 0) {
                    val headingText = (paraLines?.joinToString("\n") ?: firstLine).trim()
                    val inline = parseInlineFast(headingText, extractPlain = true)
                    val id = allocator.allocate(inline.plain, paraLine)
                    return "<h$setextDepth id=\"$id\">${inline.html}</h$setextDepth>\n"
                }

                if (smartHeadings && paraLines == null) {
                    val trimmed = firstLine.trim()
                    if (HeadingSlugifier.isSmartHeading(trimmed)) {
                        val inline = parseInlineFast(trimmed, extractPlain = true)
                        val id = allocator.allocate(inline.plain, paraLine)
                        return "<h2 id=\"$id\">${inline.html}</h2>\n"
                    }
                }

                val paraText = paraLines?.joinToString("\n") ?: firstLine
                return "<p>${parseInlineFast(paraText).html}</p>\n"
            }
            return null
        }

        fun nextChunkHtml(targetChars: Int): String {
            if (pos >= len) return ""
            val startPos = pos
            val sb = StringBuilder()
            while (pos < len) {
                val blockHtml = nextBlockHtml() ?: break
                sb.append(blockHtml)
                if (pos - startPos >= targetChars) break
            }
            return sb.toString()
        }

        fun renderAll(): String {
            val sb = StringBuilder(len)
            while (pos < len) {
                val blockHtml = nextBlockHtml() ?: break
                sb.append(blockHtml)
            }
            return sb.toString()
        }
    }
}
