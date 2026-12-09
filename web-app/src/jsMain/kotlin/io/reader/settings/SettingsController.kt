package io.reader.settings

import io.reader.core.AppConstants
import io.reader.core.CoreUtils
import io.reader.core.Preset
import io.reader.dom.BrowserAppContext
import io.reader.dom.DomUtils
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class SettingsController(
    private val ctx: BrowserAppContext,
    private val isMobileSheetLayout: () -> Boolean,
    private val onResetToolbarTimer: () -> Unit,
    private val onSettingsSectionToggle: () -> Unit
) {
    private var initialized = false
    private var currentFontFamily: String? = null
    private var currentThemeClass: String? = null
    private var themeColorMetaLookedUp = false
    private var cachedThemeColorMeta: HTMLElement? = null
    private var cachedSizeButtons: List<HTMLElement>? = null

    fun getPresets(): List<Preset> =
        if (ctx.state.ui.currentMode == AppConstants.MODE_DARK) AppConstants.DARK_PRESETS else AppConstants.LIGHT_PRESETS

    val carousel: PresetCarouselController = PresetCarouselController(
        ctx = ctx,
        getPresets = { getPresets() },
        applyPreset = { idx, anim, reset -> applyPreset(idx, anim, reset) },
        setMode = { mode, idx, reset -> setMode(mode, idx, reset) }
    )

    fun setFont(font: String) {
        val nextFont = if (font in AppConstants.VALID_FONTS) font else "sans"
        val family = AppConstants.FONT_MAP[nextFont] ?: return
        if (family == currentFontFamily) return
        currentFontFamily = family
        (ctx.doc.documentElement as? HTMLElement)?.style?.setProperty("--body-font", family)
    }

    fun setTheme(theme: String) {
        val nextTheme = if (theme in AppConstants.VALID_THEMES) theme else "claude"
        val nextClass = "theme-$nextTheme"
        ctx.doc.body?.classList?.let { cl ->
            val prev = currentThemeClass
            if (prev != null && prev != nextClass) {
                cl.remove(prev)
            } else if (prev == null) {
                val existing = (0 until cl.length).mapNotNull { cl.item(it) }
                for (name in existing) {
                    if (name.startsWith("theme-") && name != nextClass) cl.remove(name)
                }
            }
            if (currentThemeClass != nextClass) {
                cl.add(nextClass)
                currentThemeClass = nextClass
            }
        }
        val color = AppConstants.THEME_COLORS[nextTheme]
        if (color != null) {
            if (!themeColorMetaLookedUp) {
                themeColorMetaLookedUp = true
                cachedThemeColorMeta = ctx.doc.querySelector("""meta[name="theme-color"]""") as? HTMLElement
            }
            cachedThemeColorMeta?.setAttribute("content", color)
        }
    }

    fun applyPreset(index: Int, animate: Boolean = true, resetTimer: Boolean = true) {
        val list = getPresets()
        val safeIdx = CoreUtils.clampIndex(index, list.size)
        val preset = list.getOrNull(safeIdx) ?: return
        ctx.state.ui.currentPresetIndex = safeIdx
        setFont(preset.font)
        setTheme(preset.theme)
        carousel.setTrackPosition(safeIdx, animate)
        carousel.updateDots()
        carousel.updatePresetA11y()
        if (resetTimer) onResetToolbarTimer()
    }

    fun setMode(mode: String, presetIndex: Int = 0, resetTimer: Boolean = true) {
        val nextMode = if (mode == AppConstants.MODE_DARK) AppConstants.MODE_DARK else AppConstants.MODE_LIGHT
        ctx.state.ui.currentMode = nextMode
        ctx.els.modeLight?.let { btn ->
            val active = nextMode == AppConstants.MODE_LIGHT
            btn.classList.toggle("active", active)
            btn.setAttribute("aria-pressed", if (active) "true" else "false")
        }
        ctx.els.modeDark?.let { btn ->
            val active = nextMode == AppConstants.MODE_DARK
            btn.classList.toggle("active", active)
            btn.setAttribute("aria-pressed", if (active) "true" else "false")
        }
        carousel.buildPresetCarousel(presetIndex)
        applyPreset(ctx.state.ui.currentPresetIndex, animate = false, resetTimer = resetTimer)
    }

    fun setSize(size: String) {
        val content = ctx.els.readerContent ?: return
        val nextSize = if (size in AppConstants.VALID_SIZES) size else "medium"
        content.classList.remove("fs-small", "fs-medium", "fs-large", "fs-xl")
        content.classList.add("fs-$nextSize")
        val buttons = cachedSizeButtons ?: run {
            val nodes = ctx.doc.querySelectorAll("[data-size]")
            (0 until nodes.length).mapNotNull { nodes.item(it) as? HTMLElement }.also { cachedSizeButtons = it }
        }
        for (btn in buttons) {
            val active = btn.getAttribute("data-size") == nextSize
            btn.classList.toggle("active", active)
            btn.setAttribute("aria-pressed", if (active) "true" else "false")
        }
    }

    fun setSettingsSectionExpanded(section: HTMLElement?, expanded: Boolean) {
        if (section == null) return
        val toggle = section.querySelector(".settings-section-toggle") as? HTMLElement
        val panelId = toggle?.getAttribute("aria-controls").orEmpty()
        val panel = if (panelId.isNotEmpty()) {
            ctx.doc.getElementById(panelId) as? HTMLElement
        } else {
            section.querySelector(".settings-section-panel") as? HTMLElement
        }
        section.classList.toggle("is-open", expanded)
        toggle?.setAttribute("aria-expanded", if (expanded) "true" else "false")
        if (panel != null) {
            panel.hidden = !expanded
            panel.setAttribute("aria-hidden", if (expanded) "false" else "true")
        }
        if (section.getAttribute("data-settings-section") == "listen") {
            val interactive = ctx.state.tts.supported && (expanded || ctx.state.tts.isSpeaking)
            ctx.els.readerContent?.classList?.toggle("tts-interactive", interactive)
        }
    }

    fun resetSettingsSections() {
        for (section in ctx.els.settingsSections) {
            setSettingsSectionExpanded(section, section.getAttribute("data-settings-section") == "theme")
        }
        carousel.updateThemeSettingsSummary()
    }

    fun toggleSettingsSection(section: HTMLElement?) {
        if (section == null) return
        val expanded = !section.classList.contains("is-open")
        if (expanded) {
            for (other in ctx.els.settingsSections) {
                if (other !== section) setSettingsSectionExpanded(other, false)
            }
        }
        setSettingsSectionExpanded(section, expanded)
        onResetToolbarTimer()
        onSettingsSectionToggle()
        if (expanded && isMobileSheetLayout() && ctx.els.toolbar != null) {
            window.requestAnimationFrame {
                val opts: dynamic = js("({ block: 'nearest' })")
                section.asDynamic().scrollIntoView(opts)
            }
        }
    }

    fun setLineHeight(rawValue: String) {
        val next = CoreUtils.clampNumber(rawValue, 1.4, 2.6, AppConstants.DEFAULT_LINE_HEIGHT)
        setLineHeight(next)
    }

    fun setLineHeight(value: Double) {
        val next = CoreUtils.clampNumber(value, 1.4, 2.6, AppConstants.DEFAULT_LINE_HEIGHT)
        val formatted = DomUtils.formatFixed(next, 2)
        ctx.els.lineHeightInput?.value = next.toString()
        ctx.els.lineHeightVal?.textContent = formatted
        ctx.els.readerContent?.style?.lineHeight = next.toString()
    }

    fun setLetterSpacing(rawValue: String) {
        val next = CoreUtils.clampNumber(rawValue, -0.03, 0.15, AppConstants.DEFAULT_LETTER_SPACING)
        setLetterSpacing(next)
    }

    fun setLetterSpacing(value: Double) {
        val clamped = CoreUtils.clampNumber(value, -0.03, 0.15, AppConstants.DEFAULT_LETTER_SPACING)
        val rounded = DomUtils.formatFixed(clamped, 3).toDouble()
        ctx.els.letterSpacingInput?.value = rounded.toString()
        ctx.els.letterSpacingVal?.textContent = "${rounded}em"
        ctx.els.readerContent?.style?.letterSpacing = "${rounded}em"
    }

    fun updateMarginStyle(rawValue: String) {
        val parsed = CoreUtils.clampNumber(rawValue, 12.0, 80.0, AppConstants.DEFAULT_MARGIN.toDouble())
        updateMarginStyle(parsed)
    }

    fun updateMarginStyle(value: Double) {
        val content = ctx.els.readerContent ?: return
        var padding = CoreUtils.clampNumber(value, 12.0, 80.0, AppConstants.DEFAULT_MARGIN.toDouble())
        val width = window.innerWidth
        if (width <= 640) {
            val mobileMax = if (width > 0) max(24.0, floor(width * 0.14)) else 48.0
            padding = min(padding, mobileMax)
        }
        val rounded = padding.roundToInt()
        ctx.els.marginVal?.textContent = "${rounded}px"
        ctx.els.marginInput?.setAttribute("aria-valuetext", "${rounded}px")
        content.style.paddingLeft = "${padding}px"
        content.style.paddingRight = "${padding}px"
    }

    fun bindEvents() {
        if (initialized) return
        initialized = true
        ctx.els.modeLight?.addEventListener("click", { setMode(AppConstants.MODE_LIGHT) })
        ctx.els.modeDark?.addEventListener("click", { setMode(AppConstants.MODE_DARK) })

        val sizeButtons = ctx.doc.querySelectorAll("[data-size]")
        for (i in 0 until sizeButtons.length) {
            val btn = sizeButtons.item(i) as? HTMLElement ?: continue
            btn.addEventListener("click", {
                setSize(btn.getAttribute("data-size") ?: "medium")
            })
        }

        ctx.els.arrowLeft?.addEventListener("click", { carousel.prevPreset() })
        ctx.els.arrowRight?.addEventListener("click", { carousel.nextPreset() })

        for (toggle in ctx.els.settingsSectionToggles) {
            toggle.addEventListener("click", {
                val section = toggle.closest("[data-settings-section]") as? HTMLElement
                toggleSettingsSection(section)
            })
        }

        val passiveOpts: dynamic = js("({ passive: true })")
        ctx.els.presetWindow?.let { presetWin ->
            presetWin.addEventListener("touchstart", { ev ->
                val touches = ev.asDynamic().touches
                if ((touches?.length as? Int) == 1 && carousel.canStartCarouselDrag(ev.target)) {
                    carousel.startCarouselDrag((touches[0].clientX as? Double) ?: 0.0)
                }
            }, passiveOpts)
            presetWin.addEventListener("touchmove", { ev ->
                val touches = ev.asDynamic().touches
                if (ctx.state.ui.isDraggingCarousel && (touches?.length as? Int) == 1) {
                    carousel.moveCarouselDrag((touches[0].clientX as? Double) ?: 0.0)
                }
            }, passiveOpts)
            presetWin.addEventListener("touchend", { carousel.endCarouselDrag() }, passiveOpts)
            presetWin.addEventListener("touchcancel", { carousel.endCarouselDrag() }, passiveOpts)

            presetWin.addEventListener("mousedown", { ev ->
                val me = ev as MouseEvent
                if (me.button.toInt() == 0 && carousel.canStartCarouselDrag(me.target)) {
                    carousel.startCarouselDrag(me.clientX.toDouble())
                }
            })
            presetWin.addEventListener("click", { ev ->
                if (DomUtils.hasSelectedText() || ctx.state.ui.isDraggingCarousel) return@addEventListener
                if (ctx.state.ui.lastCarouselDragDistance > 5.0) {
                    ctx.state.ui.lastCarouselDragDistance = 0.0
                    return@addEventListener
                }
                val target = DomUtils.getElementTarget(ev.target) ?: return@addEventListener
                if (target.closest("a, button, input, select, textarea") != null) return@addEventListener
                val card = target.closest(".preset-card") as? HTMLElement ?: return@addEventListener
                val idx = card.getAttribute("data-index")?.toIntOrNull() ?: return@addEventListener
                applyPreset(idx)
            })
            presetWin.addEventListener("keydown", { ev ->
                val ke = ev as KeyboardEvent
                if (ke.altKey || ke.ctrlKey || ke.metaKey || ke.shiftKey) return@addEventListener
                when (ke.key) {
                    "ArrowRight" -> {
                        ke.preventDefault()
                        carousel.nextPreset()
                    }
                    "ArrowLeft" -> {
                        ke.preventDefault()
                        carousel.prevPreset()
                    }
                    "Enter", " " -> {
                        ke.preventDefault()
                        applyPreset(ctx.state.ui.currentPresetIndex)
                    }
                }
            })
        }

        window.addEventListener("mousemove", { ev ->
            if (ctx.state.ui.isDraggingCarousel) {
                val me = ev as MouseEvent
                carousel.moveCarouselDrag(me.clientX.toDouble())
            }
        })
        window.addEventListener("mouseup", { carousel.endCarouselDrag() })
        window.addEventListener("blur", { carousel.endCarouselDrag() })

        val gestureTarget = ctx.els.readerView ?: ctx.els.readerContent
        if (gestureTarget != null) {
            carousel.attachGestureArea(gestureTarget)
        }

        ctx.els.lineHeightInput?.let { inp ->
            inp.addEventListener("input", { setLineHeight(inp.value) })
        }
        ctx.els.letterSpacingInput?.let { inp ->
            inp.addEventListener("input", { setLetterSpacing(inp.value) })
        }
        ctx.els.marginInput?.let { inp ->
            inp.addEventListener("input", { updateMarginStyle(inp.value) })
        }
    }
}
