package io.reader.tts

import io.reader.core.AppConstants

data class TextChunk(val text: String, val startOffset: Int, val endOffset: Int)

data class VoiceInfo(
    val name: String,
    val lang: String,
    val voiceURI: String,
    val isDefault: Boolean
)

data class WordSpanRange(
    val startOffset: Int,
    val endOffset: Int,
    val wordIndex: Int,
    val chunkIndex: Int = -1
)

object TtsCore {
    fun isWhitespaceChar(ch: Char): Boolean {
        val code = ch.code
        if (code == 32 || (code in 9..13)) return true
        if (code < 128) return false
        if (code == 160) return true
        return ch.isWhitespace()
    }

    fun isWhitespaceAt(str: String, idx: Int): Boolean = isWhitespaceChar(str[idx])

    fun hasNonWhitespace(str: String): Boolean {
        for (i in 0 until str.length) {
            if (!isWhitespaceChar(str[i])) return true
        }
        return false
    }

    /**
     * Splits [text] into utterance chunks targeting [targetLen] characters, preferring:
     * 1) sentence boundaries ([.!?] + whitespace or EOF) >= start + 80
     * 2) clause boundaries ([,;:] + whitespace or EOF) >= start + 80
     * 3) any whitespace
     * 4) hard split at [targetLen]
     * Never bisects a UTF-16 surrogate pair.
     */
    fun chunkText(
        text: String,
        baseOffset: Int = 0,
        targetLen: Int = AppConstants.CHUNK_TARGET
    ): List<TextChunk> {
        val out = ArrayList<TextChunk>()
        val len = text.length
        var start = 0
        while (start < len) {
            if (len - start <= targetLen) {
                out.add(TextChunk(text.substring(start), baseOffset + start, baseOffset + len))
                break
            }
            val end = start + targetLen
            val minBreak = start + 80
            val limit = if (end < len) end else len - 1
            var splitAt = -1

            // 1. Sentence boundary [.!?]
            var i = limit
            while (i >= minBreak) {
                val c = text[i].code
                if (c == 46 || c == 33 || c == 63) {
                    if (i + 1 == len || isWhitespaceChar(text[i + 1])) {
                        splitAt = i + 1
                        break
                    }
                }
                i -= 1
            }

            // 2. Clause boundary [,;:]
            if (splitAt == -1) {
                i = limit
                while (i >= minBreak) {
                    val c = text[i].code
                    if (c == 44 || c == 59 || c == 58) {
                        if (i + 1 == len || isWhitespaceChar(text[i + 1])) {
                            splitAt = i + 1
                            break
                        }
                    }
                    i -= 1
                }
            }

            // 3. Whitespace fallback
            if (splitAt == -1) {
                i = limit
                while (i > start) {
                    if (isWhitespaceChar(text[i])) {
                        splitAt = i
                        break
                    }
                    i -= 1
                }
            }

            if (splitAt == -1) splitAt = end

            // Never split between a UTF-16 high surrogate and its low surrogate
            if (splitAt > start && splitAt < len) {
                val prevCode = text[splitAt - 1].code
                if (prevCode in 0xD800..0xDBFF) {
                    if (splitAt - 1 > start) splitAt -= 1 else splitAt += 1
                }
            }

            out.add(TextChunk(text.substring(start, splitAt), baseOffset + start, baseOffset + splitAt))
            start = splitAt
            while (start < len && isWhitespaceChar(text[start])) {
                start += 1
            }
        }
        return out
    }

    fun deduplicateAndSortVoices(voices: List<VoiceInfo>): List<VoiceInfo> {
        val seen = HashSet<String>(voices.size)
        val unique = ArrayList<VoiceInfo>(voices.size)
        for (voice in voices) {
            val key = "${voice.name}\u0000${voice.lang}"
            if (seen.add(key)) {
                unique.add(voice)
            }
        }
        return unique.sortedWith(
            Comparator { a, b ->
                if (a.isDefault != b.isDefault) return@Comparator if (a.isDefault) -1 else 1
                val langCmp = a.lang.compareTo(b.lang, ignoreCase = true)
                if (langCmp != 0) return@Comparator langCmp
                a.name.compareTo(b.name, ignoreCase = true)
            }
        )
    }

    fun resolveVoiceIndex(
        voices: List<VoiceInfo>,
        previousSelection: String?,
        userLanguage: String? = "en-US"
    ): Int {
        if (voices.isEmpty()) return -1
        if (!previousSelection.isNullOrEmpty()) {
            val idx = voices.indexOfFirst { it.voiceURI == previousSelection }
            if (idx >= 0) return idx
            val numIdx = previousSelection.toIntOrNull()
            if (numIdx != null && numIdx in voices.indices) return numIdx
        }
        val lang = (userLanguage?.takeIf { it.isNotBlank() } ?: "en-US").replace('_', '-')
        val exactLang = voices.indexOfFirst {
            it.lang.replace('_', '-').equals(lang, ignoreCase = true)
        }
        if (exactLang >= 0) return exactLang
        val family = lang.substringBefore('-')
        val familyMatch = voices.indexOfFirst {
            it.lang.isNotEmpty() &&
                it.lang.replace('_', '-').substringBefore('-').equals(family, ignoreCase = true)
        }
        if (familyMatch >= 0) return familyMatch
        val defaultIdx = voices.indexOfFirst { it.isDefault }
        if (defaultIdx >= 0) return defaultIdx
        return 0
    }

    /**
     * O(1) current/next-word fast path with O(log n) binary search fallback.
     */
    fun findWordIndexByChar(
        words: List<WordSpanRange>,
        charIndex: Int,
        hintIndex: Int = -1
    ): Int {
        val len = words.size
        if (len == 0 || charIndex < words[0].startOffset) return -1
        if (hintIndex in 0 until len) {
            val curr = words[hintIndex]
            if (charIndex >= curr.startOffset && charIndex < curr.endOffset) return hintIndex
            if (hintIndex + 1 < len) {
                val next = words[hintIndex + 1]
                if (charIndex >= next.startOffset && charIndex < next.endOffset) return hintIndex + 1
            }
        }
        var low = 0
        var high = len - 1
        var best = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val w = words[mid]
            if (w.startOffset <= charIndex) {
                if (charIndex < w.endOffset) return mid
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }

    fun findFirstWordEndingAfter(words: List<WordSpanRange>, charOffset: Int): Int {
        val len = words.size
        if (len == 0) return -1
        var low = 0
        var high = len - 1
        var best = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (words[mid].endOffset > charOffset) {
                best = mid
                high = mid - 1
            } else {
                low = mid + 1
            }
        }
        return best
    }

    fun nextSpeedStep(currentRate: Double): Double =
        AppConstants.SPEED_STEPS.firstOrNull { it > currentRate + 0.049 }
            ?: AppConstants.SPEED_STEPS.first()

    fun formatRateLabel(rate: Double): String {
        val tenths = kotlin.math.round(rate * 10.0).toInt()
        val whole = tenths / 10
        val frac = kotlin.math.abs(tenths % 10)
        return "$whole.${frac}x"
    }
}
