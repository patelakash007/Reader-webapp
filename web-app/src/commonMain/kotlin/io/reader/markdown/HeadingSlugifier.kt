package io.reader.markdown

object HeadingSlugifier {
    private val SMART_HEADING_RE = Regex("^[A-Z][A-Z0-9 \\t:—–-]{2,55}[A-Z0-9]$")
    private val SMART_HEADING_ACRONYM_RE = Regex(
        "^[A-Z0-9]{2,6}(?:[ \\t]+(?:AND|OR)[ \\t]+[A-Z0-9]{2,6})+$",
        RegexOption.IGNORE_CASE
    )
    private val SMART_HEADING_EXCLUDED_RE = Regex(
        "^(?:PLEASE|NOTE|WARNING|CAUTION|DO NOT|NOTICE)\\b",
        RegexOption.IGNORE_CASE
    )

    fun isSmartHeading(trimmed: String): Boolean {
        val len = trimmed.length
        if (len < 4 || len > 55) return false
        val first = trimmed[0].code
        if (first < 65 || first > 90) return false
        val last = trimmed[len - 1].code
        if (!((last in 65..90) || (last in 48..57))) return false
        if (trimmed.contains('\n') || trimmed.contains('\r')) return false
        if (!SMART_HEADING_RE.matches(trimmed)) return false
        if (SMART_HEADING_ACRONYM_RE.matches(trimmed)) return false
        if (SMART_HEADING_EXCLUDED_RE.containsMatchIn(trimmed)) return false

        var wordCount = 0
        var hasLongWord = false
        var wordLen = 0
        for (i in 0..len) {
            val code = if (i < len) trimmed[i].code else 32
            if (code == 32 || code == 9) {
                if (wordLen > 0) {
                    wordCount += 1
                    if (wordLen >= 4) hasLongWord = true
                    wordLen = 0
                }
            } else {
                wordLen += 1
            }
        }
        return hasLongWord || wordCount >= 2
    }

    private fun slugifyUnicode(text: String): String {
        val lower = text.lowercase().trim()
        if (lower.isEmpty()) return ""
        val sb = StringBuilder(lower.length)
        var pendingDash = false
        var i = 0
        while (i < lower.length) {
            val ch = lower[i]
            when {
                ch.isLetterOrDigit() -> {
                    if (pendingDash && sb.isNotEmpty()) sb.append('-')
                    pendingDash = false
                    sb.append(ch)
                }
                ch == '-' || ch.isWhitespace() -> {
                    if (sb.isNotEmpty()) pendingDash = true
                }
                ch.isHighSurrogate() && i + 1 < lower.length && lower[i + 1].isLowSurrogate() -> {
                    // Non-BMP letter/digit (e.g. CJK Extension B, mathematical alphanumerics)
                    // Skip symbol/emoji surrogates; keep supplementary scripts (U+10000..U+10FFFF outside emoji blocks)
                    val cp = 0x10000 + ((ch.code - 0xD800) shl 10) + (lower[i + 1].code - 0xDC00)
                    val isLikelyLetter = cp in 0x10000..0x10FFF || cp in 0x20000..0x3FFFF
                    if (isLikelyLetter) {
                        if (pendingDash && sb.isNotEmpty()) sb.append('-')
                        pendingDash = false
                        sb.append(ch)
                        sb.append(lower[i + 1])
                    }
                    i += 1
                }
                else -> Unit // strip punctuation/symbols
            }
            i += 1
        }
        return sb.toString()
    }

    fun slugify(text: String): String {
        if (text.isEmpty()) return ""
        val len = text.length
        if (len <= 256) {
            val buf = CharArray(len)
            var outLen = 0
            var pendingDash = false
            var asciiOnly = true
            for (i in 0 until len) {
                val code = text[i].code
                if (code >= 128) {
                    asciiOnly = false
                    break
                }
                when {
                    code in 65..90 -> {
                        if (pendingDash && outLen > 0) buf[outLen++] = '-'
                        pendingDash = false
                        buf[outLen++] = (code + 32).toChar()
                    }
                    (code in 97..122) || (code in 48..57) -> {
                        if (pendingDash && outLen > 0) buf[outLen++] = '-'
                        pendingDash = false
                        buf[outLen++] = code.toChar()
                    }
                    code == 45 || code == 32 || code == 9 || code == 10 || code == 13 || code == 12 -> {
                        if (outLen > 0) pendingDash = true
                    }
                }
            }
            if (asciiOnly) {
                return if (outLen == 0) "" else buf.concatToString(0, outLen)
            }
        }
        return slugifyUnicode(text)
    }
}

class HeadingIdAllocator {
    private val usedHeadingIds = HashSet<String>()
    private val headingCounters = HashMap<String, Int>()

    fun allocate(rawText: String, lineIndex: Int): String {
        val baseSlug = HeadingSlugifier.slugify(rawText).ifEmpty { "heading-$lineIndex" }
        var id = baseSlug
        if (id in usedHeadingIds || id in ReservedDomIds.ALL) {
            var counter = headingCounters[baseSlug] ?: 1
            while ("$baseSlug-$counter" in usedHeadingIds || "$baseSlug-$counter" in ReservedDomIds.ALL) {
                counter += 1
            }
            id = "$baseSlug-$counter"
            headingCounters[baseSlug] = counter + 1
        }
        usedHeadingIds.add(id)
        return id
    }
}
