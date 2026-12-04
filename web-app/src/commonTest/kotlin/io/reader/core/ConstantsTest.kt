package io.reader.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConstantsTest {
    @Test
    fun numericDefaultsAndLimitsMatchSpec() {
        assertEquals(1_000_000, AppConstants.MAX_EXTRACTED_TEXT_CHARS)
        assertEquals(1.85, AppConstants.DEFAULT_LINE_HEIGHT)
        assertEquals(-0.015, AppConstants.DEFAULT_LETTER_SPACING)
        assertEquals(24, AppConstants.DEFAULT_MARGIN)
        assertEquals(1.0, AppConstants.DEFAULT_VOICE_RATE)

        assertEquals(190, AppConstants.CHUNK_TARGET)
        assertEquals(180, AppConstants.WORDS_PER_MIN)
        assertEquals(100, AppConstants.BOUNDARY_FALLBACK_MS)
        assertEquals(250, AppConstants.VOICE_POLL_MS)
        assertEquals(5_000, AppConstants.VOICE_POLL_TIMEOUT)
        assertEquals(10_000, AppConstants.KEEP_ALIVE_MS)
        assertEquals(15_000, AppConstants.PAGEHIDE_CANCEL_TIMEOUT)
    }

    @Test
    fun stateAndModeConstantsMatchSpec() {
        assertEquals("idle", AppConstants.STATE_IDLE)
        assertEquals("playing", AppConstants.STATE_PLAYING)
        assertEquals("paused", AppConstants.STATE_PAUSED)
        assertEquals(3, setOf(AppConstants.STATE_IDLE, AppConstants.STATE_PLAYING, AppConstants.STATE_PAUSED).size)

        assertEquals("light", AppConstants.MODE_LIGHT)
        assertEquals("dark", AppConstants.MODE_DARK)
    }

    @Test
    fun validSizesFontsAndSpeedStepsMatchSpec() {
        assertEquals(4, AppConstants.VALID_SIZES.size)
        assertEquals(setOf("small", "medium", "large", "xl"), AppConstants.VALID_SIZES)

        assertEquals(3, AppConstants.VALID_FONTS.size)
        assertEquals(setOf("sans", "serif", "mono"), AppConstants.VALID_FONTS)

        assertEquals(listOf(0.8, 1.0, 1.2, 1.5, 1.8, 2.0), AppConstants.SPEED_STEPS)
        assertTrue(AppConstants.DEFAULT_VOICE_RATE in AppConstants.SPEED_STEPS)
        for (i in 1 until AppConstants.SPEED_STEPS.size) {
            assertTrue(AppConstants.SPEED_STEPS[i] > AppConstants.SPEED_STEPS[i - 1])
        }
    }

    @Test
    fun fontMapHasExactLocalSystemStacks() {
        assertEquals(AppConstants.VALID_FONTS, AppConstants.FONT_MAP.keys)
        assertEquals(
            """Charter, "Bitstream Charter", "Sitka Text", Cambria, Georgia, serif""",
            AppConstants.FONT_MAP["serif"]
        )
        assertEquals(
            """system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif""",
            AppConstants.FONT_MAP["sans"]
        )
        assertEquals(
            """ui-monospace, "Cascadia Code", "Source Code Pro", Menlo, Monaco, Consolas, monospace""",
            AppConstants.FONT_MAP["mono"]
        )
    }

    @Test
    fun themeColorsHasAll20ExactEntriesInOrder() {
        val expected = listOf(
            "claude" to "#faf8f5",
            "zen" to "#ffffff",
            "stark" to "#ffffff",
            "paper" to "#faf8f3",
            "cream" to "#fbfaf8",
            "kindle" to "#f4ecd8",
            "github" to "#ffffff",
            "amber" to "#fffbeb",
            "newspaper" to "#f0ece0",
            "lavender" to "#f5f0ff",
            "dark" to "#1a1a1a",
            "void" to "#000000",
            "carbon" to "#121212",
            "midnight" to "#0a0a0f",
            "obsidian" to "#1e1e1e",
            "dracula" to "#282a36",
            "nord" to "#2e3440",
            "catppuccin" to "#1e1e2e",
            "forest" to "#1c2e1c",
            "ink" to "#0f172a"
        )
        assertEquals(20, AppConstants.THEME_COLORS.size)
        assertEquals(expected, AppConstants.THEME_COLORS.entries.map { it.key to it.value })

        val hexPattern = Regex("^#[0-9a-f]{6}$")
        for ((theme, hex) in AppConstants.THEME_COLORS) {
            assertTrue(hexPattern.matches(hex), "Theme '$theme' has invalid hex '$hex'")
        }

        assertEquals(20, AppConstants.VALID_THEMES.size)
        assertEquals(AppConstants.THEME_COLORS.keys, AppConstants.VALID_THEMES)
    }

    @Test
    fun lightPresetsHaveExact10EntriesInOrder() {
        val expected = listOf(
            Preset(name = "Claude", font = "sans", theme = "claude", desc = "Clean warm system sans"),
            Preset(name = "Zen", font = "sans", theme = "zen", desc = "Pure minimal white"),
            Preset(name = "Stark", font = "sans", theme = "stark", desc = "Bold high contrast"),
            Preset(name = "Book", font = "serif", theme = "paper", desc = "Long-form book reading"),
            Preset(name = "Classic", font = "serif", theme = "cream", desc = "Traditional print feel"),
            Preset(name = "Kindle", font = "serif", theme = "kindle", desc = "E-ink sepia warmth"),
            Preset(name = "GitHub", font = "mono", theme = "github", desc = "Developer monospace"),
            Preset(name = "Amber", font = "sans", theme = "amber", desc = "High contrast warm"),
            Preset(name = "Newspaper", font = "serif", theme = "newspaper", desc = "Old school print"),
            Preset(name = "Lavender", font = "sans", theme = "lavender", desc = "Soft purple calm")
        )
        assertEquals(10, AppConstants.LIGHT_PRESETS.size)
        assertEquals(expected, AppConstants.LIGHT_PRESETS)
    }

    @Test
    fun darkPresetsHaveExact10EntriesInOrder() {
        val expected = listOf(
            Preset(name = "Night", font = "sans", theme = "dark", desc = "Deep black OLED"),
            Preset(name = "Void", font = "sans", theme = "void", desc = "Pure black void"),
            Preset(name = "Carbon", font = "sans", theme = "carbon", desc = "Material dark grey"),
            Preset(name = "Midnight", font = "serif", theme = "midnight", desc = "Purple dark elegance"),
            Preset(name = "Obsidian", font = "sans", theme = "obsidian", desc = "Note app dark"),
            Preset(name = "Dracula", font = "mono", theme = "dracula", desc = "Famous code dark"),
            Preset(name = "Nord", font = "sans", theme = "nord", desc = "Arctic blue dark"),
            Preset(name = "Catppuccin", font = "sans", theme = "catppuccin", desc = "Pastel dark cozy"),
            Preset(name = "Forest", font = "sans", theme = "forest", desc = "Green night easy"),
            Preset(name = "Ink", font = "serif", theme = "ink", desc = "Navy scholarly")
        )
        assertEquals(10, AppConstants.DARK_PRESETS.size)
        assertEquals(expected, AppConstants.DARK_PRESETS)
    }

    @Test
    fun presetsCrossCheckWithThemesAndFonts() {
        val allPresets = AppConstants.LIGHT_PRESETS + AppConstants.DARK_PRESETS
        assertEquals(20, allPresets.size)

        for (preset in allPresets) {
            assertTrue(preset.name.isNotBlank())
            assertTrue(preset.font.isNotBlank())
            assertTrue(preset.theme.isNotBlank())
            assertTrue(preset.desc.isNotBlank())
            assertTrue(preset.font in AppConstants.VALID_FONTS)
            assertTrue(preset.font in AppConstants.FONT_MAP)
            assertTrue(preset.theme in AppConstants.VALID_THEMES)
            assertTrue(preset.theme in AppConstants.THEME_COLORS)
        }

        assertEquals(AppConstants.VALID_THEMES, allPresets.map { it.theme }.toSet())
        assertEquals(20, allPresets.map { it.name }.toSet().size)
        assertEquals(AppConstants.THEME_COLORS.keys.toList(), allPresets.map { it.theme })
    }

    @Test
    fun modelsDefaultValuesMatchContextSpec() {
        val ui = ReaderUiState()
        assertEquals("", ui.currentText)
        assertEquals(0, ui.currentPresetIndex)
        assertEquals(AppConstants.MODE_LIGHT, ui.currentMode)
        assertNull(ui.toolbarTimerId)
        assertNull(ui.gestureHintTimerId)
        assertNull(ui.statusTimerId)
        assertEquals(0.0, ui.dragStartX)
        assertEquals(0.0, ui.dragCurrentX)
        assertEquals(0, ui.dragStartIndex)
        assertFalse(ui.isDraggingCarousel)
        assertEquals(0.0, ui.carouselWidth)
        assertEquals(0.0, ui.gestureStartX)
        assertEquals(0.0, ui.gestureStartY)
        assertEquals(0L, ui.gestureStartTime)
        assertFalse(ui.isGesture)
        assertEquals(0.0, ui.lastCarouselDragDistance)

        val reader = ReaderRuntimeState()
        assertEquals(0, reader.activeRenderId)
        assertNull(reader.flushRender)
        var flushed = false
        reader.flushRender = { flushed = true }
        assertEquals(1, reader.cancelPendingRender())
        assertEquals(1, reader.activeRenderId)
        assertNull(reader.flushRender)
        assertFalse(flushed)
        assertEquals(2, reader.cancelPendingRender())
        assertEquals(2, reader.activeRenderId)

        val tts = TtsSessionState()
        assertEquals("", tts.voicesSignature)
        assertEquals("", tts.fullSpokenText)
        assertEquals(0, tts.chunkIndex)
        assertEquals(-1, tts.currentWordIndex)
        assertEquals(AppConstants.STATE_IDLE, tts.state)
        assertFalse(tts.finishing)
        assertFalse(tts.chunkHasBoundary)
        assertNull(tts.estimateTimerId)
        assertNull(tts.keepAliveTimerId)
        assertNull(tts.pageHideTimerId)
        assertEquals(0, tts.speechGeneration)
        assertFalse(tts.visibilityInterrupted)
        assertFalse(tts.speechCanceledWhileHidden)
        assertEquals(0L, tts.pausedAt)
        assertFalse(tts.isSpeaking)
        assertFalse(tts.supported)
        assertFalse(tts.isMobile)

        val stateA = AppState()
        val stateB = AppState()
        assertNotSame(stateA.ui, stateB.ui)
        assertNotSame(stateA.reader, stateB.reader)
        assertNotSame(stateA.tts, stateB.tts)
    }
}
