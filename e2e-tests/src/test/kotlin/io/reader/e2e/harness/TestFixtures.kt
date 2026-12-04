package io.reader.e2e.harness

/**
 * Self-contained opaque-box ground-truth specifications and reusable fixtures for
 * Reader-webapp E2E testing across Tiers 1-4.
 *
 * Intentionally has ZERO imports from `:web-app` or `:service-worker`.
 */
object TestFixtures {

    const val EXPECTED_TITLE = "Reader Webapp - Minimal Text & Markdown Reader"
    const val INITIAL_THEME_COLOR = "#faf8f5"
    const val EXPECTED_CSP =
        "default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; " +
            "img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'none'"

    val MANIFEST_ICONS: List<String> = listOf(
        "icons/icon-192.png",
        "icons/icon-512.png",
        "icons/maskable-192.png",
        "icons/maskable-512.png"
    )

    /** All 47 static DOM element IDs present in index.html. */
    val ALL_STATIC_DOM_IDS: List<String> = listOf(
        "app",
        "progressBar",
        "sheetBackdrop",
        "mobileFab",
        "inputView",
        "pasteArea",
        "readBtn",
        "clearBtn",
        "statusMessage",
        "readerView",
        "backBtn",
        "toolbar",
        "bottomSheetHandle",
        "settingsDrawer",
        "themeSettingsSummary",
        "themeSettingsPanel",
        "arrowLeft",
        "presetWindow",
        "presetTrack",
        "arrowRight",
        "presetDots",
        "modeLight",
        "modeDark",
        "textSettingsPanel",
        "lineHeightVal",
        "lineHeightInput",
        "letterSpacingVal",
        "letterSpacingInput",
        "marginVal",
        "marginInput",
        "listenSettingsPanel",
        "ttsBtn",
        "ttsStopBtn",
        "voiceSelect",
        "voiceRateVal",
        "voiceRateInput",
        "readerContent",
        "readerStatusMessage",
        "audioPlayerBar",
        "audioPlayPauseBtn",
        "audioStopBtn",
        "audioStatusText",
        "audioSpeedBtn",
        "gestureHint",
        "gestureHintText",
        "gestureHintSub",
        "loader"
    )

    /** All 48 reserved DOM IDs (47 static + dynamic liveAnnouncer), lowercase for slug collision checks. */
    val ALL_RESERVED_DOM_IDS: Set<String> =
        (ALL_STATIC_DOM_IDS + "liveAnnouncer").map(String::lowercase).toSet()

    data class PresetSpec(
        val index: Int,
        val mode: String,
        val name: String,
        val fontKey: String,
        val theme: String,
        val themeColor: String,
        val desc: String
    ) {
        val themeClass: String get() = "theme-$theme"
        val modeLabel: String get() = if (mode == "dark") "Dark" else "Light"
        val summaryText: String get() = "$name, $modeLabel"
        val gestureSubText: String get() = "$modeLabel \u00B7 $desc"
    }

    val LIGHT_PRESETS: List<PresetSpec> = listOf(
        PresetSpec(0, "light", "Claude", "sans", "claude", "#faf8f5", "Clean warm system sans"),
        PresetSpec(1, "light", "Zen", "sans", "zen", "#ffffff", "Pure minimal white"),
        PresetSpec(2, "light", "Stark", "sans", "stark", "#ffffff", "Bold high contrast"),
        PresetSpec(3, "light", "Book", "serif", "paper", "#faf8f3", "Long-form book reading"),
        PresetSpec(4, "light", "Classic", "serif", "cream", "#fbfaf8", "Traditional print feel"),
        PresetSpec(5, "light", "Kindle", "serif", "kindle", "#f4ecd8", "E-ink sepia warmth"),
        PresetSpec(6, "light", "GitHub", "mono", "github", "#ffffff", "Developer monospace"),
        PresetSpec(7, "light", "Amber", "sans", "amber", "#fffbeb", "High contrast warm"),
        PresetSpec(8, "light", "Newspaper", "serif", "newspaper", "#f0ece0", "Old school print"),
        PresetSpec(9, "light", "Lavender", "sans", "lavender", "#f5f0ff", "Soft purple calm")
    )

    val DARK_PRESETS: List<PresetSpec> = listOf(
        PresetSpec(0, "dark", "Night", "sans", "dark", "#1a1a1a", "Deep black OLED"),
        PresetSpec(1, "dark", "Void", "sans", "void", "#000000", "Pure black void"),
        PresetSpec(2, "dark", "Carbon", "sans", "carbon", "#121212", "Material dark grey"),
        PresetSpec(3, "dark", "Midnight", "serif", "midnight", "#0a0a0f", "Purple dark elegance"),
        PresetSpec(4, "dark", "Obsidian", "sans", "obsidian", "#1e1e1e", "Note app dark"),
        PresetSpec(5, "dark", "Dracula", "mono", "dracula", "#282a36", "Famous code dark"),
        PresetSpec(6, "dark", "Nord", "sans", "nord", "#2e3440", "Arctic blue dark"),
        PresetSpec(7, "dark", "Catppuccin", "sans", "catppuccin", "#1e1e2e", "Pastel dark cozy"),
        PresetSpec(8, "dark", "Forest", "sans", "forest", "#1c2e1c", "Green night easy"),
        PresetSpec(9, "dark", "Ink", "serif", "ink", "#0f172a", "Navy scholarly")
    )

    val ALL_PRESETS: List<PresetSpec> = LIGHT_PRESETS + DARK_PRESETS

    val FONT_STACKS: Map<String, String> = mapOf(
        "sans" to """system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif""",
        "serif" to """Charter, "Bitstream Charter", "Sitka Text", Cambria, Georgia, serif""",
        "mono" to """ui-monospace, "Cascadia Code", "Source Code Pro", Menlo, Monaco, Consolas, monospace"""
    )

    val FONT_STACK_TOKENS: Map<String, String> = mapOf(
        "sans" to "sans-serif",
        "serif" to "Georgia",
        "mono" to "monospace"
    )

    val DESKTOP_FONT_SIZES: Map<String, String> = mapOf(
        "small" to "16px",
        "medium" to "19.5px",
        "large" to "23px",
        "xl" to "27px"
    )

    val MOBILE_FONT_SIZES: Map<String, String> = mapOf(
        "small" to "15.5px",
        "medium" to "18px",
        "large" to "21px",
        "xl" to "24px"
    )

    data class RangeSpec(
        val id: String,
        val valId: String,
        val min: String,
        val max: String,
        val step: String,
        val defaultVal: String,
        val defaultDisplay: String
    )

    val RANGE_SPECS: Map<String, RangeSpec> = mapOf(
        "lineHeight" to RangeSpec("lineHeightInput", "lineHeightVal", "1.4", "2.6", "0.05", "1.85", "1.85"),
        "letterSpacing" to RangeSpec("letterSpacingInput", "letterSpacingVal", "-0.03", "0.15", "0.005", "-0.015", "-0.015em"),
        "margin" to RangeSpec("marginInput", "marginVal", "12", "80", "4", "24", "24px"),
        "voiceRate" to RangeSpec("voiceRateInput", "voiceRateVal", "0.5", "2.5", "0.1", "1.0", "1.0x")
    )

    val SPEED_STEPS: List<String> = listOf("0.8x", "1.0x", "1.2x", "1.5x", "1.8x", "2.0x")
    val SPEED_STEP_VALUES: List<Double> = listOf(0.8, 1.0, 1.2, 1.5, 1.8, 2.0)

    const val MAX_EXTRACTED_TEXT_CHARS = 1_000_000
    const val CHUNK_WRAP_THRESHOLD = 10_000
    const val STREAM_THRESHOLD = 30_000

    fun expectedMobileMarginCap(viewportWidth: Int): Int =
        maxOf(24, (viewportWidth * 0.14).toInt())

    // Exact user-visible messages
    const val MSG_PASTE_FIRST = "Please paste text first."
    const val MSG_TEXT_CLEARED = "Text cleared."
    const val MSG_LIMIT_EXCEEDED =
        "This pasted text contains too much extracted text for the browser reader. Limit is 1,000,000 characters."
    val MSG_LIMIT_EXCEEDED_REGEX = Regex("pasted text.*1,?000,?000", RegexOption.IGNORE_CASE)

    const val AUDIO_READY = "Speech Ready"
    const val AUDIO_SPEAKING = "Speaking..."
    const val AUDIO_PAUSED = "Paused"
    const val AUDIO_HINT = "Click word to speak"

    const val MSG_TTS_UNSUPPORTED = "Text-to-speech is not supported in your browser."
    const val MSG_TTS_NO_CONTENT = "No text content available to read."
    const val MSG_TTS_PERMISSION_DENIED =
        "Speech permission was denied. Check your browser audio settings."
    const val MSG_TTS_STOPPED_UNEXPECTEDLY =
        "Speech playback stopped unexpectedly. Try another voice or browser."

    const val LIVE_TTS_STARTED = "Text-to-speech started."
    const val LIVE_TTS_PAUSED = "Text-to-speech paused."
    const val LIVE_TTS_RESUMED = "Text-to-speech resumed."
    const val LIVE_TTS_STOPPED = "Text-to-speech stopped."

    // Reusable opaque-box Markdown & text fixtures
    val SIMPLE_ARTICLE_MARKDOWN: String = """
        # Reading Companion

        Welcome to a clean, distraction-free reading session.

        Paragraph two verifies steady typography, natural spacing, and spoken word tracking.
    """.trimIndent()

    val RICH_GFM_MARKDOWN: String = """
        # Level One Heading
        ## Level Two Heading
        ### Level Three Heading
        #### Level Four Heading
        ##### Level Five Heading
        ###### Level Six Heading

        Setext Title One
        ================

        Setext Title Two
        ----------------

        A paragraph with *italic star*, _italic underscore_, **bold star**, __bold underscore__, ~~strikethrough~~, `inlineCode()`, and escaped \*literal stars\*.

        Line with hard break  
        continues on the next line.

        > Quoted insight for thoughtful reading.

        - Unordered alpha
          - Nested child item
        - Unordered beta

        3. Ordered third
        4. Ordered fourth

        - [x] Completed task item
        - [ ] Pending task item

        ---

        ```kotlin
        fun greet(name: String): String = "Hello, ${'$'}name"
        ```

            indentedCodeLine(42)

        | Metric | Center Aligned | Right Value |
        | :--- | :---: | ---: |
        | Latency | Fast | 12ms |
        | Throughput | High | 9900 |

        Links: [Inline Example](https://example.com/docs?a=1&b=two%20words), <https://example.org/auto>, https://example.net/bare, and [Ref Link][ref1].

        ![System diagram](https://example.com/diagram.png)

        [ref1]: https://example.com/reference
    """.trimIndent()

    val SMART_HEADINGS_AND_IDS_MARKDOWN: String = """
        INTRODUCTION

        Opening prose paragraph under smart heading.

        CHAPTER ONE OVERVIEW

        More details for chapter one.

        PLEASE READ CAREFULLY

        NOTE ABOUT ACCESS

        WARNING SYSTEM HOT

        CAUTION WET FLOOR

        DO NOT DISTRIBUTE

        NOTICE TO USERS

        CPU AND GPU

        HTML OR CSS

        # Repeated Section

        First repeated body.

        # Repeated Section

        Second repeated body.

        # Repeated Section

        Third repeated body.

        # Café Résumé 東京

        Unicode heading body.

        # Toolbar

        # App

        # ReaderContent

        # Loader

        # LiveAnnouncer
    """.trimIndent()

    val XSS_ADVERSARIAL_MARKDOWN: String = """
        # Security Audit Sample

        <script>window.__xssExecuted = 'script';</script>
        <img src="x" onerror="window.__xssExecuted = 'img'">
        <svg onload="window.__xssExecuted = 'svg'"></svg>
        <iframe src="javascript:window.__xssExecuted='iframe'"></iframe>

        Unsafe links:
        - [js link](javascript:window.__xssExecuted='js')
        - [dec entity](&#106;avascript:window.__xssExecuted='dec')
        - [hex entity](&#x6a;avascript:window.__xssExecuted='hex')
        - [colon entity](java&colon;script:window.__xssExecuted='colon')
        - [data link](data:text/html,<script>window.__xssExecuted='data'</script>)
        - [protocol relative](//evil.example/payload)

        Safe links:
        - [Safe Query](https://example.com/search?q=a&b=1%20c)
        - [Mail Link](mailto:reader@example.com)
        - [Anchor Link](#security-audit-sample)
    """.trimIndent()

    val REDOS_PATHOLOGICAL_MARKDOWN: String = buildString {
        appendLine("# Pathological Input Resilience")
        appendLine()
        appendLine("[a](b".repeat(500))
        appendLine()
        appendLine("*".repeat(400) + " end")
        appendLine()
        appendLine("_".repeat(400) + " end")
        appendLine()
        appendLine("~".repeat(400) + " end")
        appendLine()
        appendLine("> ".repeat(120) + "deeply quoted text")
    }

    /**
     * Generates deterministic multi-chapter Markdown of at least [minChars] characters
     * for chunk-wrapping (>10k), streaming (>30k), and large-book (>40k) tests.
     */
    fun generateChunkedDoc(minChars: Int): String {
        val sb = StringBuilder(minChars + 1024)
        var chapter = 1
        while (sb.length < minChars) {
            sb.append("## Chapter ").append(chapter).append(" — Long Form Reading\n\n")
            repeat(4) { para ->
                sb.append("Chapter ").append(chapter)
                    .append(" paragraph ").append(para + 1)
                    .append(": Clear typography, steady cadence, and responsive incremental rendering ")
                    .append("keep large documents smooth and accessible across desktop and mobile devices. ")
                    .append("Every sentence maintains natural rhythm for silent reading and speech playback.\n\n")
            }
            chapter++
        }
        return sb.toString()
    }

    /**
     * Generates deterministic plain text of exact character length [exactChars].
     */
    fun generateExactLengthText(exactChars: Int): String {
        require(exactChars >= 0) { "exactChars must be non-negative" }
        if (exactChars == 0) return ""
        val unit = "Alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu.\n"
        val sb = StringBuilder(exactChars)
        while (sb.length + unit.length <= exactChars) {
            sb.append(unit)
        }
        val remaining = exactChars - sb.length
        if (remaining > 0) {
            sb.append(unit.substring(0, remaining))
        }
        return sb.toString()
    }
}
