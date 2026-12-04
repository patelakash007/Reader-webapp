package io.reader.core

import kotlin.math.max
import kotlin.math.min

object CoreUtils {
    /**
     * Escapes HTML special characters matching `src/utils.mjs:escapeHtml`:
     * `&` -> `&amp;`, `<` -> `&lt;`, `>` -> `&gt;`, `"` -> `&quot;`, `'` -> `&#039;`.
     * Returns `""` for `null`, and returns `str` unchanged without allocation when no
     * escapable characters are present.
     */
    fun escapeHtml(str: String?): String {
        if (str == null) return ""
        val len = str.length
        var result: StringBuilder? = null
        var lastIndex = 0
        for (i in 0 until len) {
            val replacement = when (str[i]) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&#039;"
                else -> continue
            }
            val sb = result ?: StringBuilder(len + 16).also { result = it }
            if (lastIndex != i) sb.append(str, lastIndex, i)
            sb.append(replacement)
            lastIndex = i + 1
        }
        val sb = result ?: return str
        if (lastIndex < len) sb.append(str, lastIndex, len)
        return sb.toString()
    }

    /**
     * Returns `true` if [value] contains at least one character other than the 7 whitespace
     * codes skipped by `src/utils.mjs:hasTextContent` (space 32, LF 10, CR 13, TAB 9,
     * FF 12, VT 11, NBSP 160). Returns `false` for `null`, empty, or whitespace-only strings.
     */
    fun hasTextContent(value: String?): Boolean {
        if (value == null) return false
        for (i in 0 until value.length) {
            val code = value[i].code
            if (code > 32 && code != 160) return true
            if (code != 32 && code != 10 && code != 13 && code != 9 && code != 12 && code != 11 && code != 160) {
                return true
            }
        }
        return false
    }

    /**
     * Formats [error] into a user-facing message, returning [fallback] when [error] is `null`
     * or its message is `null`, empty, or whitespace-only (including NBSP).
     */
    fun formatError(error: Throwable?, fallback: String = "Unexpected error."): String {
        val message = error?.message ?: return fallback
        return if (message.isNotBlank() && hasTextContent(message)) message else fallback
    }

    /**
     * Clamps [value] to `[min, max]`, returning [fallback] if [value] is non-finite
     * (`NaN`, `+Infinity`, `-Infinity`).
     *
     * NOTE: Parameter order is `(value, min, max, fallback)` per PROJECT.md § Interface Contracts #1
     * (unlike legacy JS `utils.mjs` which used `(value, fallback, min, max)`).
     */
    fun clampNumber(value: Double, min: Double, max: Double, fallback: Double): Double {
        if (!value.isFinite()) return fallback
        return min(max(value, min), max)
    }

    private val DECIMAL_NUMBER_REGEX =
        Regex("^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?$")

    /**
     * Platform-neutral ECMAScript WhiteSpace + LineTerminator predicate so string trimming
     * behaves identically on JVM and Kotlin/JS (including NBSP `\u00A0` and BOM `\uFEFF`,
     * while not stripping ASCII control chars `\u001C..\u001F`).
     */
    private fun isJsWhitespace(ch: Char): Boolean = when (ch.code) {
        0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020,
        0x00A0, 0x1680, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF -> true
        in 0x2000..0x200A -> true
        else -> false
    }

    /**
     * Convenience overload parsing a string numeric value (e.g., HTML range input value)
     * before clamping with `(value, min, max, fallback)`.
     *
     * Uses a strict platform-neutral decimal regex after trimming JS whitespace so Java-only
     * float suffixes (`"1.5d"`, `"1.5f"`, `"1.5D"`, `"1.5F"`) and Java hex floats (`"0x1.0p3"`)
     * are rejected identically on both JVM and Kotlin/JS.
     */
    fun clampNumber(value: String?, min: Double, max: Double, fallback: Double): Double {
        val trimmed = value?.trim { isJsWhitespace(it) } ?: return fallback
        if (!DECIMAL_NUMBER_REGEX.matches(trimmed)) return fallback
        val parsed = trimmed.toDoubleOrNull() ?: return fallback
        return clampNumber(parsed, min, max, fallback)
    }

    /**
     * Clamps [index] into `[0, max(length - 1, 0)]`. Returns `0` whenever `length <= 0` or `index <= 0`.
     */
    fun clampIndex(index: Int, length: Int): Int {
        if (length <= 0) return 0
        val maxIndex = length - 1
        return when {
            index < 0 -> 0
            index > maxIndex -> maxIndex
            else -> index
        }
    }

    /**
     * Pure capability-matrix decision matching `src/utils.mjs:isMobileDevice` (L65-75).
     * Touch laptops with hover + fine pointer return `false`; phones/tablets return `true`.
     */
    fun isMobileCapabilities(
        hasTouch: Boolean,
        hasHover: Boolean,
        hasFinePointer: Boolean,
        isCoarsePointer: Boolean
    ): Boolean {
        if (!hasTouch) return false
        if (hasHover && hasFinePointer) return false
        if (isCoarsePointer && !hasFinePointer) return true
        return !hasHover
    }
}
