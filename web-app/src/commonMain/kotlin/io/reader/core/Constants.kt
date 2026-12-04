package io.reader.core

object AppConstants {
    const val MAX_EXTRACTED_TEXT_CHARS: Int = 1_000_000

    const val DEFAULT_LINE_HEIGHT: Double = 1.85
    const val DEFAULT_LETTER_SPACING: Double = -0.015
    const val DEFAULT_MARGIN: Int = 24
    const val DEFAULT_VOICE_RATE: Double = 1.0

    const val CHUNK_TARGET: Int = 190
    const val WORDS_PER_MIN: Int = 180
    const val BOUNDARY_FALLBACK_MS: Int = 100
    const val VOICE_POLL_MS: Int = 250
    const val VOICE_POLL_TIMEOUT: Int = 5_000
    const val KEEP_ALIVE_MS: Int = 10_000
    const val PAGEHIDE_CANCEL_TIMEOUT: Int = 15_000

    const val STATE_IDLE: String = "idle"
    const val STATE_PLAYING: String = "playing"
    const val STATE_PAUSED: String = "paused"

    const val MODE_LIGHT: String = "light"
    const val MODE_DARK: String = "dark"

    private const val SERIF_STACK: String =
        """Charter, "Bitstream Charter", "Sitka Text", Cambria, Georgia, serif"""
    private const val SANS_STACK: String =
        """system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif"""
    private const val MONO_STACK: String =
        """ui-monospace, "Cascadia Code", "Source Code Pro", Menlo, Monaco, Consolas, monospace"""

    val VALID_SIZES: Set<String> = setOf("small", "medium", "large", "xl")

    val VALID_FONTS: Set<String> = setOf("sans", "serif", "mono")

    val FONT_MAP: Map<String, String> = mapOf(
        "serif" to SERIF_STACK,
        "sans" to SANS_STACK,
        "mono" to MONO_STACK
    )

    val THEME_COLORS: Map<String, String> = mapOf(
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

    val VALID_THEMES: Set<String> = THEME_COLORS.keys.toSet()

    val LIGHT_PRESETS: List<Preset> = listOf(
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

    val DARK_PRESETS: List<Preset> = listOf(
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

    val SPEED_STEPS: List<Double> = listOf(0.8, 1.0, 1.2, 1.5, 1.8, 2.0)
}
