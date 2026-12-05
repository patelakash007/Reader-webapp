package io.reader.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UtilsTest {
    @Test
    fun escapeHtmlHandlesNullEmptyAndPlainText() {
        assertEquals("", CoreUtils.escapeHtml(null))
        assertEquals("", CoreUtils.escapeHtml(""))
        assertEquals("Plain text 123 日本語 😀", CoreUtils.escapeHtml("Plain text 123 日本語 😀"))
    }

    @Test
    fun escapeHtmlEscapesAllFiveSpecialChars() {
        assertEquals("&amp;", CoreUtils.escapeHtml("&"))
        assertEquals("&lt;", CoreUtils.escapeHtml("<"))
        assertEquals("&gt;", CoreUtils.escapeHtml(">"))
        assertEquals("&quot;", CoreUtils.escapeHtml("\""))
        assertEquals("&#039;", CoreUtils.escapeHtml("'"))
        assertEquals("&amp;&lt;&gt;&quot;&#039;", CoreUtils.escapeHtml("&<>\"'"))
        assertEquals(
            "&lt;script&gt;alert(&#039;xss&#039; &amp; &quot;1&quot;)&lt;/script&gt;",
            CoreUtils.escapeHtml("<script>alert('xss' & \"1\")</script>")
        )
        assertEquals("&amp;amp;", CoreUtils.escapeHtml("&amp;"))
        assertEquals("&lt;start", CoreUtils.escapeHtml("<start"))
        assertEquals("mid&amp;dle", CoreUtils.escapeHtml("mid&dle"))
        assertEquals("end&#039;", CoreUtils.escapeHtml("end'"))
        assertEquals("&lt;&lt;&gt;&gt;", CoreUtils.escapeHtml("<<>>"))
    }

    @Test
    fun hasTextContentHandlesNullEmptyAndAllWhitespaceCodes() {
        assertFalse(CoreUtils.hasTextContent(null))
        assertFalse(CoreUtils.hasTextContent(""))
        assertFalse(CoreUtils.hasTextContent(" "))
        assertFalse(CoreUtils.hasTextContent("\t"))
        assertFalse(CoreUtils.hasTextContent("\r"))
        assertFalse(CoreUtils.hasTextContent("\n"))
        assertFalse(CoreUtils.hasTextContent("\u000B"))
        assertFalse(CoreUtils.hasTextContent("\u000C"))
        assertFalse(CoreUtils.hasTextContent("\u00A0"))
        assertFalse(CoreUtils.hasTextContent("   \t\r\n\u000B\u000C\u00A0   "))
    }

    @Test
    fun hasTextContentReturnsTrueForNonWhitespaceContent() {
        assertTrue(CoreUtils.hasTextContent("a"))
        assertTrue(CoreUtils.hasTextContent("  x  "))
        assertTrue(CoreUtils.hasTextContent("\u00A0x"))
        assertTrue(CoreUtils.hasTextContent("0"))
        assertTrue(CoreUtils.hasTextContent("."))
        assertTrue(CoreUtils.hasTextContent("日本語"))
        assertTrue(CoreUtils.hasTextContent("😀"))
        assertTrue(CoreUtils.hasTextContent("\u0000"))
    }

    @Test
    fun formatErrorHandlesNullBlankWhitespaceAndNormalMessages() {
        assertEquals("Unexpected error.", CoreUtils.formatError(null))
        assertEquals("Custom fallback", CoreUtils.formatError(null, "Custom fallback"))
        assertEquals("Unexpected error.", CoreUtils.formatError(RuntimeException()))
        assertEquals("Custom fallback", CoreUtils.formatError(RuntimeException(), "Custom fallback"))
        assertEquals("Unexpected error.", CoreUtils.formatError(IllegalStateException("")))
        assertEquals("Unexpected error.", CoreUtils.formatError(IllegalStateException("   \t\r\n  ")))
        assertEquals("Unexpected error.", CoreUtils.formatError(IllegalStateException("\u00A0")))
        assertEquals("Something broke", CoreUtils.formatError(IllegalArgumentException("Something broke")))
        assertEquals("  padded message  ", CoreUtils.formatError(IllegalArgumentException("  padded message  ")))
    }

    @Test
    fun clampNumberDoubleHandlesBoundsAndNonFiniteValues() {
        // In-range (positive, zero, negative)
        assertEquals(1.85, CoreUtils.clampNumber(1.85, 1.4, 2.6, 2.0))
        assertEquals(0.0, CoreUtils.clampNumber(0.0, -1.0, 1.0, 0.5))
        assertEquals(-0.015, CoreUtils.clampNumber(-0.015, -0.03, 0.15, 0.0))

        // Below min, above max, exact boundaries
        assertEquals(1.4, CoreUtils.clampNumber(0.5, 1.4, 2.6, 1.85))
        assertEquals(2.6, CoreUtils.clampNumber(5.0, 1.4, 2.6, 1.85))
        assertEquals(1.4, CoreUtils.clampNumber(1.4, 1.4, 2.6, 1.85))
        assertEquals(2.6, CoreUtils.clampNumber(2.6, 1.4, 2.6, 1.85))

        // Realistic typography & TTS ranges
        assertEquals(-0.03, CoreUtils.clampNumber(-0.5, -0.03, 0.15, -0.015))
        assertEquals(0.15, CoreUtils.clampNumber(0.5, -0.03, 0.15, -0.015))
        assertEquals(12.0, CoreUtils.clampNumber(4.0, 12.0, 80.0, 24.0))
        assertEquals(80.0, CoreUtils.clampNumber(120.0, 12.0, 80.0, 24.0))
        assertEquals(0.5, CoreUtils.clampNumber(0.1, 0.5, 2.5, 1.0))
        assertEquals(2.5, CoreUtils.clampNumber(3.0, 0.5, 2.5, 1.0))

        // Non-finite values return fallback
        assertEquals(1.85, CoreUtils.clampNumber(Double.NaN, 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber(Double.POSITIVE_INFINITY, 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber(Double.NEGATIVE_INFINITY, 1.4, 2.6, 1.85))

        // Equal and inverted bounds do not throw
        assertEquals(2.0, CoreUtils.clampNumber(5.0, 2.0, 2.0, 1.0))
        assertEquals(2.0, CoreUtils.clampNumber(5.0, 10.0, 2.0, 1.0))
    }

    @Test
    fun clampNumberStringOverloadHandlesValidInvalidAndNonFiniteStrings() {
        assertEquals(1.85, CoreUtils.clampNumber(null, 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber("", 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber("   ", 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber("not-a-number", 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber("NaN", 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber("Infinity", 1.4, 2.6, 1.85))
        assertEquals(1.85, CoreUtils.clampNumber("-Infinity", 1.4, 2.6, 1.85))

        assertEquals(1.85, CoreUtils.clampNumber("1.85", 1.4, 2.6, 2.0))
        assertEquals(2.5, CoreUtils.clampNumber(" 2.5 ", 1.4, 2.6, 2.0))
        assertEquals(-0.015, CoreUtils.clampNumber("-0.015", -0.03, 0.15, 0.0))
        assertEquals(1.4, CoreUtils.clampNumber("0.1", 1.4, 2.6, 1.85))
        assertEquals(2.6, CoreUtils.clampNumber("999", 1.4, 2.6, 1.85))
    }

    @Test
    fun clampNumberStringOverloadIsCrossPlatformConsistentAcrossJvmAndJs() {
        val fallback = 9.99

        // Reject Java-only floating-point suffixes and hex floats identically on JVM and JS
        assertEquals(fallback, CoreUtils.clampNumber("1.5d", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("1.5f", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("1.5D", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("1.5F", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("0x1.0p3", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("1.5px", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("+Infinity", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber(".", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("1e", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("1e999", -10.0, 10.0, fallback))
        assertEquals(fallback, CoreUtils.clampNumber("-1e999", -10.0, 10.0, fallback))

        // Accept standard decimals, signed numbers, scientific notation, and NBSP whitespace identically
        assertEquals(10.0, CoreUtils.clampNumber("1e2", -10.0, 10.0, fallback))
        assertEquals(1.5, CoreUtils.clampNumber("+1.5", -10.0, 10.0, fallback))
        assertEquals(-0.0, CoreUtils.clampNumber("-0.0", -10.0, 10.0, fallback))
        assertEquals(0.5, CoreUtils.clampNumber(".5", -10.0, 10.0, fallback))
        assertEquals(5.0, CoreUtils.clampNumber("5.", -10.0, 10.0, fallback))
        assertEquals(1.5, CoreUtils.clampNumber("\u00A01.5", -10.0, 10.0, fallback))
        assertEquals(1.5, CoreUtils.clampNumber("\u00A0\t 1.5 \u00A0", -10.0, 10.0, fallback))
        assertEquals(1.5, CoreUtils.clampNumber("15e-1", -10.0, 10.0, fallback))
        assertEquals(-2.5, CoreUtils.clampNumber("-25E-1", -10.0, 10.0, fallback))
    }

    @Test
    fun clampIndexHandlesAllBoundsAndEdgeCases() {
        // length == 0
        assertEquals(0, CoreUtils.clampIndex(-1, 0))
        assertEquals(0, CoreUtils.clampIndex(0, 0))
        assertEquals(0, CoreUtils.clampIndex(1, 0))
        assertEquals(0, CoreUtils.clampIndex(100, 0))

        // length < 0 (including Int.MIN_VALUE overflow guard)
        assertEquals(0, CoreUtils.clampIndex(0, -1))
        assertEquals(0, CoreUtils.clampIndex(5, -10))
        assertEquals(0, CoreUtils.clampIndex(5, Int.MIN_VALUE))

        // length == 1
        assertEquals(0, CoreUtils.clampIndex(-1, 1))
        assertEquals(0, CoreUtils.clampIndex(0, 1))
        assertEquals(0, CoreUtils.clampIndex(1, 1))

        // length == 10
        assertEquals(0, CoreUtils.clampIndex(Int.MIN_VALUE, 10))
        assertEquals(0, CoreUtils.clampIndex(-5, 10))
        assertEquals(0, CoreUtils.clampIndex(-1, 10))
        assertEquals(0, CoreUtils.clampIndex(0, 10))
        assertEquals(1, CoreUtils.clampIndex(1, 10))
        assertEquals(5, CoreUtils.clampIndex(5, 10))
        assertEquals(9, CoreUtils.clampIndex(9, 10))
        assertEquals(9, CoreUtils.clampIndex(10, 10))
        assertEquals(9, CoreUtils.clampIndex(999, 10))
        assertEquals(9, CoreUtils.clampIndex(Int.MAX_VALUE, 10))
    }

    @Test
    fun isMobileCapabilitiesMatchesDeviceMatrix() {
        // Desktop without touch
        assertFalse(CoreUtils.isMobileCapabilities(hasTouch = false, hasHover = true, hasFinePointer = true, isCoarsePointer = false))
        assertFalse(CoreUtils.isMobileCapabilities(hasTouch = false, hasHover = false, hasFinePointer = false, isCoarsePointer = true))

        // Touch laptop (hover + fine pointer)
        assertFalse(CoreUtils.isMobileCapabilities(hasTouch = true, hasHover = true, hasFinePointer = true, isCoarsePointer = false))
        assertFalse(CoreUtils.isMobileCapabilities(hasTouch = true, hasHover = true, hasFinePointer = true, isCoarsePointer = true))

        // Phone / tablet (touch + coarse pointer + no hover)
        assertTrue(CoreUtils.isMobileCapabilities(hasTouch = true, hasHover = false, hasFinePointer = false, isCoarsePointer = true))

        // Coarse-only touch device reporting hover
        assertTrue(CoreUtils.isMobileCapabilities(hasTouch = true, hasHover = true, hasFinePointer = false, isCoarsePointer = true))

        // Non-hover touch device with fine pointer
        assertTrue(CoreUtils.isMobileCapabilities(hasTouch = true, hasHover = false, hasFinePointer = true, isCoarsePointer = false))
    }

    @Test
    fun readerRuntimeStateCancelPendingRenderIncrementsIdAndClearsFlushCallback() {
        val reader = ReaderRuntimeState()
        var flushed = false
        reader.flushRender = { flushed = true }

        assertEquals(1, reader.cancelPendingRender())
        assertEquals(1, reader.activeRenderId)
        assertNull(reader.flushRender)
        assertFalse(flushed)

        assertEquals(2, reader.cancelPendingRender())
        assertEquals(2, reader.activeRenderId)
    }
}
