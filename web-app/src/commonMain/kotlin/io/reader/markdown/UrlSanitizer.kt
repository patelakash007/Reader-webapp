package io.reader.markdown

import io.reader.core.CoreUtils

object UrlSanitizer {
    private val SAFE_URL_ASCII = BooleanArray(128).apply {
        for (ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#@!\$()*+,;=") {
            this[ch.code] = true
        }
    }

    private val ENCODE_URI_UNESCAPED = BooleanArray(128).apply {
        for (ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~!#\$&'()*+,/:;=?@") {
            this[ch.code] = true
        }
    }

    private val NAMED_HTML_ENTITIES: Map<String, String> = mapOf(
        "&amp;" to "&",
        "&lt;" to "<",
        "&gt;" to ">",
        "&quot;" to "\"",
        "&apos;" to "'",
        "&colon;" to ":",
        "&tab;" to "\t",
        "&newline;" to "\n",
        "&sol;" to "/",
        "&bsol;" to "\\",
        "&nbsp;" to "\u00A0"
    )

    private val DEC_ENTITY_REGEX = Regex("&#(\\d+);?")
    private val HEX_ENTITY_REGEX = Regex("&#[xX]([0-9a-fA-F]+);?")
    private val NAMED_ENTITY_REGEX = Regex(
        "&(?:amp|lt|gt|quot|apos|colon|tab|newline|sol|bsol|nbsp);",
        RegexOption.IGNORE_CASE
    )
    private val DOUBLE_ENCODED_PERCENT_REGEX = Regex("%25([0-9A-Fa-f]{2})")

    private const val HEX_DIGITS = "0123456789ABCDEF"

    private fun codePointToString(codePoint: Int): String {
        if (codePoint <= 0xFFFF) {
            return codePoint.toChar().toString()
        }
        val adjusted = codePoint - 0x10000
        val high = (0xD800 + (adjusted ushr 10)).toChar()
        val low = (0xDC00 + (adjusted and 0x3FF)).toChar()
        return "$high$low"
    }

    fun decodeHtmlAttributeValue(value: String): String {
        if (!value.contains('&')) return value
        var decoded = value
        if (decoded.contains("&#")) {
            decoded = DEC_ENTITY_REGEX.replace(decoded) { match ->
                val code = match.groupValues[1].toIntOrNull()
                if (code != null && code in 0..0x10FFFF) codePointToString(code) else match.value
            }
            decoded = HEX_ENTITY_REGEX.replace(decoded) { match ->
                val code = match.groupValues[1].toIntOrNull(16)
                if (code != null && code in 0..0x10FFFF) codePointToString(code) else match.value
            }
        }
        if (decoded.contains(';')) {
            decoded = NAMED_ENTITY_REGEX.replace(decoded) { match ->
                NAMED_HTML_ENTITIES[match.value.lowercase()] ?: match.value
            }
        }
        return decoded
    }

    /**
     * Returns `true` only for explicit allowlisted URI schemes (`http:`, `https:`, `ftp:`, `mailto:`).
     * Unlike [isAllowedProtocol], excludes relative `/` paths and `#` fragment anchors so
     * angle-bracket autolink scanning never treats `</ns:tag>` or `<#a:b>` as a link.
     */
    fun isAllowedUrlScheme(str: String): Boolean {
        val len = str.length
        if (len < 4) return false
        val lc0 = str[0].code or 32
        if (lc0 == 104) { // 'h' -> http: or https:
            if (len >= 5 &&
                (str[1].code or 32) == 116 &&
                (str[2].code or 32) == 116 &&
                (str[3].code or 32) == 112
            ) {
                val c4 = str[4].code
                if (c4 == 58) return true // http:
                if ((c4 or 32) == 115 && len >= 6 && str[5].code == 58) return true // https:
            }
            return false
        }
        if (lc0 == 102) { // 'f' -> ftp:
            return (str[1].code or 32) == 116 &&
                (str[2].code or 32) == 112 &&
                str[3].code == 58
        }
        if (lc0 == 109) { // 'm' -> mailto:
            return len >= 7 &&
                (str[1].code or 32) == 97 &&
                (str[2].code or 32) == 105 &&
                (str[3].code or 32) == 108 &&
                (str[4].code or 32) == 116 &&
                (str[5].code or 32) == 111 &&
                str[6].code == 58
        }
        return false
    }

    fun isAllowedProtocol(str: String): Boolean {
        if (str.isEmpty()) return false
        val c0 = str[0].code
        if (c0 == 47 || c0 == 35) return true // '/' or '#'
        return isAllowedUrlScheme(str)
    }

    private fun appendPercentByte(sb: StringBuilder, byteVal: Int) {
        sb.append('%')
        sb.append(HEX_DIGITS[(byteVal ushr 4) and 0xF])
        sb.append(HEX_DIGITS[byteVal and 0xF])
    }

    /**
     * Platform-neutral equivalent of JS `encodeURI(str)`: preserves RFC 3986 URI syntax characters,
     * UTF-8 percent-encodes all others, and returns `null` on unpaired UTF-16 surrogates.
     */
    private fun encodeUriCompat(str: String): String? {
        val len = str.length
        val sb = StringBuilder(len + 16)
        var i = 0
        while (i < len) {
            val ch = str[i]
            val code = ch.code
            if (code < 128 && ENCODE_URI_UNESCAPED[code]) {
                sb.append(ch)
                i += 1
                continue
            }
            val cp: Int
            if (code in 0xD800..0xDBFF) {
                if (i + 1 >= len) return null
                val low = str[i + 1].code
                if (low !in 0xDC00..0xDFFF) return null
                cp = 0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)
                i += 2
            } else if (code in 0xDC00..0xDFFF) {
                return null
            } else {
                cp = code
                i += 1
            }

            when {
                cp < 0x80 -> appendPercentByte(sb, cp)
                cp < 0x800 -> {
                    appendPercentByte(sb, 0xC0 or (cp ushr 6))
                    appendPercentByte(sb, 0x80 or (cp and 0x3F))
                }
                cp < 0x10000 -> {
                    appendPercentByte(sb, 0xE0 or (cp ushr 12))
                    appendPercentByte(sb, 0x80 or ((cp ushr 6) and 0x3F))
                    appendPercentByte(sb, 0x80 or (cp and 0x3F))
                }
                else -> {
                    appendPercentByte(sb, 0xF0 or (cp ushr 18))
                    appendPercentByte(sb, 0x80 or ((cp ushr 12) and 0x3F))
                    appendPercentByte(sb, 0x80 or ((cp ushr 6) and 0x3F))
                    appendPercentByte(sb, 0x80 or (cp and 0x3F))
                }
            }
        }
        return sb.toString()
    }

    fun normalizeSafeLinkHref(escapedUrl: String?): String? {
        if (escapedUrl.isNullOrEmpty()) return null
        var cleanUrl = if (escapedUrl.contains('&')) decodeHtmlAttributeValue(escapedUrl) else escapedUrl
        val rawLen = cleanUrl.length
        if (rawLen == 0) return null
        if (cleanUrl[0].code <= 32 || cleanUrl[rawLen - 1].code <= 32) {
            cleanUrl = cleanUrl.trim()
            if (cleanUrl.isEmpty()) return null
        }
        if (cleanUrl.length >= 2 && cleanUrl[0] == '/' && cleanUrl[1] == '/') return null
        if (!isAllowedProtocol(cleanUrl)) return null

        var allDirectSafe = true
        val len = cleanUrl.length
        for (i in 0 until len) {
            val code = cleanUrl[i].code
            if (code <= 0x1F || code == 0x7F) return null
            if (allDirectSafe && (code >= 128 || !SAFE_URL_ASCII[code])) {
                allDirectSafe = false
            }
        }
        if (allDirectSafe) return cleanUrl

        val encoded = encodeUriCompat(cleanUrl) ?: return null
        val deduped = DOUBLE_ENCODED_PERCENT_REGEX.replace(encoded, "%$1")
        return CoreUtils.escapeHtml(deduped)
    }
}
