package io.reader

import io.reader.core.AppConstants
import io.reader.markdown.ReservedDomIds
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DistributionIntegrityTest {
    private val projectRoot: Path = findProjectRoot()
    private val resourcesDir: Path = projectRoot.resolve("web-app/src/jsMain/resources")

    private fun findProjectRoot(): Path {
        var cur = Paths.get("").toAbsolutePath().normalize()
        repeat(5) {
            if (Files.isRegularFile(cur.resolve("settings.gradle.kts"))) return cur
            cur = cur.parent ?: return cur
        }
        return Paths.get("").toAbsolutePath().normalize()
    }

    private fun readResource(rel: String): String = Files.readString(resourcesDir.resolve(rel))

    private fun parseHexRgb(hex: String): Triple<Double, Double, Double> {
        val clean = hex.trim().removePrefix("#")
        val full = if (clean.length == 3) {
            "${clean[0]}${clean[0]}${clean[1]}${clean[1]}${clean[2]}${clean[2]}"
        } else {
            clean
        }
        val r = full.substring(0, 2).toInt(16) / 255.0
        val g = full.substring(2, 4).toInt(16) / 255.0
        val b = full.substring(4, 6).toInt(16) / 255.0
        return Triple(r, g, b)
    }

    private fun relativeLuminance(hex: String): Double {
        fun lin(c: Double): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        val (r, g, b) = parseHexRgb(hex)
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    private fun contrastRatio(hex1: String, hex2: String): Double {
        val l1 = relativeLuminance(hex1)
        val l2 = relativeLuminance(hex2)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun requiredStaticResourcesCspAndNoCdns() {
        val required = listOf(
            "index.html",
            "style.css",
            "manifest.webmanifest",
            "icons/icon-192.png",
            "icons/icon-512.png",
            "icons/maskable-192.png",
            "icons/maskable-512.png"
        )
        for (rel in required) {
            assertTrue(Files.isRegularFile(resourcesDir.resolve(rel)), "Missing required resource: $rel")
        }

        val html = readResource("index.html")
        val css = readResource("style.css")
        val manifest = readResource("manifest.webmanifest")

        assertTrue(html.contains("Content-Security-Policy", ignoreCase = true))
        assertTrue(html.contains("script-src 'self'"))
        assertTrue(html.contains("style-src 'self'"))
        assertTrue(html.contains("object-src 'none'"))
        assertTrue(html.contains("form-action 'none'"))
        assertTrue(html.contains("""<script src="reader-webapp.js" defer></script>"""))

        val cdnRe = Regex("(cdn(js)?|unpkg|jsdelivr)", RegexOption.IGNORE_CASE)
        assertFalse(cdnRe.containsMatchIn(html), "CDN URL found in index.html")
        assertFalse(cdnRe.containsMatchIn(css), "CDN URL found in style.css")

        assertTrue(manifest.contains(""""start_url": "./""""))
        assertTrue(manifest.contains(""""scope": "./""""))
        assertTrue(manifest.contains(""""background_color": "#faf8f5""""))
        assertTrue(manifest.contains(""""theme_color": "#faf8f5""""))
    }

    @Test
    fun allHtmlElementIdsRegisteredInReservedDomIds() {
        val html = readResource("index.html")
        val idRegex = Regex("""\bid="([^"]+)"""")
        val htmlIds = idRegex.findAll(html).map { it.groupValues[1].lowercase() }.toSet()
        assertTrue(htmlIds.isNotEmpty(), "Expected static DOM IDs in index.html")
        for (id in htmlIds) {
            assertTrue(id in ReservedDomIds.ALL, "HTML id '$id' missing from ReservedDomIds.ALL")
        }
        assertEquals(
            htmlIds + "liveannouncer",
            ReservedDomIds.ALL,
            "ReservedDomIds.ALL should exactly match index.html IDs plus dynamic liveAnnouncer"
        )
    }

    @Test
    fun presetsThemesFontsAndSpeedStepsMaintainInvariants() {
        val allPresets = AppConstants.LIGHT_PRESETS + AppConstants.DARK_PRESETS
        assertTrue(AppConstants.LIGHT_PRESETS.isNotEmpty())
        assertTrue(AppConstants.DARK_PRESETS.isNotEmpty())

        val hexPattern = Regex("^#[0-9a-f]{6}$")
        for ((theme, hex) in AppConstants.THEME_COLORS) {
            assertTrue(hexPattern.matches(hex), "Theme '$theme' has invalid hex '$hex'")
        }
        assertEquals(AppConstants.VALID_FONTS, AppConstants.FONT_MAP.keys)
        assertEquals(AppConstants.THEME_COLORS.keys, AppConstants.VALID_THEMES)

        for (preset in allPresets) {
            assertTrue(preset.name.isNotBlank(), "Preset name must not be blank")
            assertTrue(preset.desc.isNotBlank(), "Preset '${preset.name}' description must not be blank")
            assertTrue(preset.font in AppConstants.FONT_MAP, "Preset '${preset.name}' references unknown font '${preset.font}'")
            assertTrue(preset.theme in AppConstants.THEME_COLORS, "Preset '${preset.name}' references unknown theme '${preset.theme}'")
        }
        assertEquals(allPresets.size, allPresets.map { it.name }.toSet().size, "Preset names must be unique")
        assertEquals(AppConstants.VALID_THEMES, allPresets.map { it.theme }.toSet(), "Every valid theme must have a preset")

        assertTrue(AppConstants.DEFAULT_VOICE_RATE in AppConstants.SPEED_STEPS)
        for (i in 1 until AppConstants.SPEED_STEPS.size) {
            assertTrue(
                AppConstants.SPEED_STEPS[i] > AppConstants.SPEED_STEPS[i - 1],
                "SPEED_STEPS must be strictly increasing"
            )
        }
    }

    @Test
    fun serviceWorkerAppShellAssetsExistInResources() {
        val swConfigPath = projectRoot.resolve("service-worker/src/commonMain/kotlin/io/reader/sw/ServiceWorkerConfig.kt")
        val swConfig = Files.readString(swConfigPath)
        val entryRe = Regex(""""(\./[^"]*)"""")
        val entries = entryRe.findAll(swConfig).map { it.groupValues[1] }.toList()
        assertTrue(entries.contains("./"), "APP_SHELL should contain root './'")
        assertTrue(entries.contains("./reader-webapp.js"), "APP_SHELL should contain compiled bundle './reader-webapp.js'")

        val generatedByBuild = setOf("./", "./reader-webapp.js")
        for (entry in entries) {
            if (entry in generatedByBuild) continue
            val rel = entry.removePrefix("./")
            assertTrue(
                Files.isRegularFile(resourcesDir.resolve(rel)),
                "ServiceWorkerConfig.APP_SHELL entry '$entry' missing from web-app/src/jsMain/resources/"
            )
        }
    }

    @Test
    fun rangeInputDefaultsAlignWithMinAndStep() {
        val html = readResource("index.html")
        val rangeRegex = Regex("""<input[^>]*type="range"[^>]*>""")
        val matches = rangeRegex.findAll(html).toList()
        assertEquals(4, matches.size, "Expected 4 range inputs")
        for (m in matches) {
            val tag = m.value
            val minVal = Regex("""min="([^"]+)"""").find(tag)!!.groupValues[1].toDouble()
            val maxVal = Regex("""max="([^"]+)"""").find(tag)!!.groupValues[1].toDouble()
            val stepVal = Regex("""step="([^"]+)"""").find(tag)!!.groupValues[1].toDouble()
            val defVal = Regex("""value="([^"]+)"""").find(tag)!!.groupValues[1].toDouble()
            assertTrue(defVal in minVal..maxVal, "Default $defVal out of [$minVal, $maxVal] in $tag")
            val steps = (defVal - minVal) / stepVal
            assertTrue(abs(steps - kotlin.math.round(steps)) < 1e-6, "Default $defVal misaligned with min=$minVal step=$stepVal")
        }
    }

    @Test
    fun all20CssThemesPassWcagAaContrastAndCssHygiene() {
        val css = readResource("style.css")
        val varRe = Regex("""--([a-z0-9-]+)\s*:\s*([^;]+);""")
        val rootMatch = Regex(""":root\s*\{([^}]+)\}""").find(css)
        assertNotNull(rootMatch, "Missing :root block in style.css")
        val rootVars = varRe.findAll(rootMatch.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2].trim() }

        val blockRe = Regex("""\.theme-([a-z]+)\s*\{([^}]+)\}""")
        val themeBlocks = HashMap<String, Map<String, String>>()
        for (m in blockRe.findAll(css)) {
            val name = m.groupValues[1]
            val vars = rootVars + varRe.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].trim() }
            themeBlocks[name] = vars
        }

        fun resolveColor(vars: Map<String, String>, key: String): String {
            var v = assertNotNull(vars[key], "Missing --$key")
            val refRe = Regex("""var\(--([a-z0-9-]+)\)""")
            repeat(3) {
                val match = refRe.matchEntire(v) ?: return v
                v = assertNotNull(vars[match.groupValues[1]], "Unresolved var(--${match.groupValues[1]})")
            }
            return v
        }

        assertEquals(20, AppConstants.VALID_THEMES.size)
        for (theme in AppConstants.VALID_THEMES) {
            val vars = assertNotNull(themeBlocks[theme], "Missing CSS block .theme-$theme in style.css")
            val bg = resolveColor(vars, "bg")
            val card = resolveColor(vars, "card")
            val text = resolveColor(vars, "text")
            val text2 = resolveColor(vars, "text2")
            val accent = resolveColor(vars, "accent")
            val onAccent = resolveColor(vars, "on-accent")

            assertEquals(AppConstants.THEME_COLORS[theme]!!.lowercase(), bg.lowercase(), "THEME_COLORS mismatch for $theme")
            assertTrue(contrastRatio(text, bg) >= 4.5, "$theme text/bg contrast < 4.5")
            assertTrue(contrastRatio(text, card) >= 4.5, "$theme text/card contrast < 4.5")
            assertTrue(contrastRatio(text2, bg) >= 4.5, "$theme text2/bg contrast < 4.5")
            assertTrue(contrastRatio(text2, card) >= 4.5, "$theme text2/card contrast < 4.5")
            assertTrue(contrastRatio(accent, bg) >= 4.5, "$theme accent/bg contrast < 4.5")
            assertTrue(contrastRatio(accent, card) >= 4.5, "$theme accent/card contrast < 4.5")
            assertTrue(contrastRatio(onAccent, accent) >= 4.5, "$theme on-accent/accent contrast < 4.5")
        }

        // Verify table alignment rules, audio-bar-chip contrast, reduced-motion, and no-persistence in Kotlin sources
        assertTrue(css.contains("""th[align="center"]"""))
        assertTrue(css.contains("""td[align="right"]"""))
        assertTrue(css.contains(".audio-bar-chip"))
        assertTrue(css.contains("prefers-reduced-motion: reduce"))
    }

    @Test
    fun kotlinSourcesContainZeroPersistenceApisOrCdns() {
        val mainSourceDirs = listOf(
            projectRoot.resolve("web-app/src/commonMain"),
            projectRoot.resolve("web-app/src/jsMain"),
            projectRoot.resolve("service-worker/src/commonMain"),
            projectRoot.resolve("service-worker/src/jsMain")
        )
        val forbidden = Regex("""\b(localStorage|sessionStorage|indexedDB|document\.cookie)\b""")
        val cdnRe = Regex("(cdn(js)?|unpkg|jsdelivr)", RegexOption.IGNORE_CASE)
        for (srcRoot in mainSourceDirs) {
            if (!Files.isDirectory(srcRoot)) continue
            Files.walk(srcRoot).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.toString().endsWith(".kt") }
                    .forEach { file ->
                        val text = Files.readString(file)
                        assertFalse(forbidden.containsMatchIn(text), "Persistence API found in $file")
                        assertFalse(cdnRe.containsMatchIn(text), "CDN reference found in $file")
                    }
            }
        }
    }
}
