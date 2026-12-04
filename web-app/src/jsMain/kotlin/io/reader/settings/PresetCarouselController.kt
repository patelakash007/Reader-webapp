package io.reader.settings

import io.reader.core.AppConstants
import io.reader.core.CoreUtils
import io.reader.core.Preset
import io.reader.dom.BrowserAppContext
import io.reader.dom.DomUtils
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.EventTarget
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent
import kotlin.js.Date
import kotlin.math.abs

class PresetCarouselController(
    private val ctx: BrowserAppContext,
    private val getPresets: () -> List<Preset>,
    private val applyPreset: (index: Int, animate: Boolean, resetTimer: Boolean) -> Unit,
    private val setMode: (mode: String, presetIndex: Int, resetTimer: Boolean) -> Unit
) {
    private var carouselRafId: Int? = null
    private var cachedDots: List<HTMLElement>? = null
    private var cachedCards: List<HTMLElement>? = null
    private var activeDotIndex: Int = -1
    private var activeCardIndex: Int = -1

    private val blockedGestureSelector = listOf(
        "a", "button", "input", "select", "textarea", "label", "pre", "code", "table", ".table-wrap",
        "[contenteditable]", "[role=\"button\"]", "[role=\"link\"]", "[role=\"slider\"]",
        "[role=\"textbox\"]", "[role=\"combobox\"]", "[role=\"checkbox\"]", "[role=\"radio\"]",
        "#toolbar", ".audio-player-bar", "#backBtn"
    ).joinToString(",")

    private val interactiveShortcutSelector =
        "input, select, textarea, button, a, [contenteditable=\"true\"], [role=\"button\"], [role=\"slider\"], [role=\"textbox\"], [role=\"combobox\"]"

    fun setTrackPosition(index: Int, animate: Boolean) {
        val track = ctx.els.presetTrack ?: return
        track.classList.toggle("snapping", animate)
        track.classList.toggle("dragging", false)
        track.style.transform = "translate3d(-${index * 100}%, 0, 0)"
    }

    fun updateDots() {
        val dotsEl = ctx.els.presetDots ?: return
        val currentIdx = ctx.state.ui.currentPresetIndex
        val cached = cachedDots
        if (!cached.isNullOrEmpty()) {
            if (activeDotIndex in cached.indices && activeDotIndex != currentIdx) {
                cached[activeDotIndex].classList.remove("active")
            }
            if (currentIdx in cached.indices) {
                cached[currentIdx].classList.add("active")
            }
            activeDotIndex = currentIdx
            return
        }
        val nodes = dotsEl.querySelectorAll(".preset-dot")
        for (i in 0 until nodes.length) {
            (nodes.item(i) as? HTMLElement)?.classList?.toggle("active", i == currentIdx)
        }
    }

    fun updateThemeSettingsSummary() {
        val summary = ctx.els.themeSettingsSummary ?: return
        val preset = getPresets().getOrNull(ctx.state.ui.currentPresetIndex)
        val modeLabel = if (ctx.state.ui.currentMode == AppConstants.MODE_DARK) "Dark" else "Light"
        val summaryText = "${preset?.name ?: "Preset"}, $modeLabel"
        if (summary.textContent != summaryText) {
            summary.textContent = summaryText
        }
    }

    fun updatePresetA11y() {
        val win = ctx.els.presetWindow ?: return
        val track = ctx.els.presetTrack ?: return
        val currentIdx = ctx.state.ui.currentPresetIndex
        val preset = getPresets().getOrNull(currentIdx) ?: return
        win.setAttribute(
            "aria-label",
            "Reading preset carousel. Current preset: ${preset.name}. Use left and right arrow keys to change presets."
        )
        val cached = cachedCards
        if (!cached.isNullOrEmpty()) {
            if (activeCardIndex in cached.indices && activeCardIndex != currentIdx) {
                cached[activeCardIndex].setAttribute("aria-hidden", "true")
            }
            if (currentIdx in cached.indices) {
                cached[currentIdx].setAttribute("aria-hidden", "false")
            }
            activeCardIndex = currentIdx
        } else {
            val cards = track.querySelectorAll(".preset-card")
            for (i in 0 until cards.length) {
                (cards.item(i) as? HTMLElement)?.setAttribute("aria-hidden", if (i == currentIdx) "false" else "true")
            }
        }
        updateThemeSettingsSummary()
    }

    fun buildPresetCarousel(selectedIndex: Int = ctx.state.ui.currentPresetIndex) {
        val list = getPresets()
        val safeIdx = CoreUtils.clampIndex(selectedIndex, list.size)
        ctx.state.ui.currentPresetIndex = safeIdx

        ctx.els.presetTrack?.let { track ->
            track.innerHTML = list.mapIndexed { idx, preset ->
                """<div class="preset-card" data-index="$idx" aria-hidden="${if (idx == safeIdx) "false" else "true"}">
                  <div class="preset-name">${CoreUtils.escapeHtml(preset.name)}</div>
                  <div class="preset-desc">${CoreUtils.escapeHtml(preset.desc)}</div>
                </div>"""
            }.joinToString("")
            val nodes = track.querySelectorAll(".preset-card")
            cachedCards = (0 until nodes.length).mapNotNull { nodes.item(it) as? HTMLElement }
            activeCardIndex = safeIdx
        }

        ctx.els.presetDots?.let { dots ->
            dots.innerHTML = list.mapIndexed { idx, _ ->
                """<div class="preset-dot ${if (idx == safeIdx) "active" else ""}"></div>"""
            }.joinToString("")
            val nodes = dots.querySelectorAll(".preset-dot")
            cachedDots = (0 until nodes.length).mapNotNull { nodes.item(it) as? HTMLElement }
            activeDotIndex = safeIdx
        }

        setTrackPosition(safeIdx, animate = false)
        updatePresetA11y()
    }

    fun showGestureHint(preset: Preset?) {
        val hint = ctx.els.gestureHint ?: return
        val text = ctx.els.gestureHintText ?: return
        if (preset == null) return
        text.textContent = preset.name
        ctx.els.gestureHintSub?.let { sub ->
            val modeLabel = if (ctx.state.ui.currentMode == AppConstants.MODE_DARK) "Dark" else "Light"
            sub.textContent = if (preset.desc.isNotEmpty()) "$modeLabel \u00B7 ${preset.desc}" else modeLabel
        }
        hint.classList.add("show")
        ctx.state.ui.gestureHintTimerId?.let { window.clearTimeout(it) }
        ctx.state.ui.gestureHintTimerId = window.setTimeout({
            ctx.els.gestureHint?.classList?.remove("show")
        }, 900)
    }

    fun nextPreset(showHint: Boolean = true) {
        val list = getPresets()
        if (ctx.state.ui.currentPresetIndex >= list.lastIndex) {
            val nextMode = if (ctx.state.ui.currentMode == AppConstants.MODE_DARK) AppConstants.MODE_LIGHT else AppConstants.MODE_DARK
            setMode(nextMode, 0, true)
            if (showHint) showGestureHint(getPresets().firstOrNull())
            return
        }
        ctx.state.ui.currentPresetIndex = (ctx.state.ui.currentPresetIndex + 1) % list.size
        applyPreset(ctx.state.ui.currentPresetIndex, true, true)
        if (showHint) showGestureHint(list.getOrNull(ctx.state.ui.currentPresetIndex))
    }

    fun prevPreset(showHint: Boolean = true) {
        val list = getPresets()
        if (ctx.state.ui.currentPresetIndex <= 0) {
            val nextMode = if (ctx.state.ui.currentMode == AppConstants.MODE_DARK) AppConstants.MODE_LIGHT else AppConstants.MODE_DARK
            val targetList = if (nextMode == AppConstants.MODE_DARK) AppConstants.DARK_PRESETS else AppConstants.LIGHT_PRESETS
            val lastIdx = targetList.lastIndex
            setMode(nextMode, lastIdx, true)
            if (showHint) showGestureHint(targetList.getOrNull(lastIdx))
            return
        }
        ctx.state.ui.currentPresetIndex = (ctx.state.ui.currentPresetIndex - 1 + list.size) % list.size
        applyPreset(ctx.state.ui.currentPresetIndex, true, true)
        if (showHint) showGestureHint(list.getOrNull(ctx.state.ui.currentPresetIndex))
    }

    private fun getCarouselWidth(): Double {
        val w = ctx.els.presetWindow?.getBoundingClientRect()?.width ?: 0.0
        return if (w > 0.0) w else 1.0
    }

    private fun renderCarouselDrag() {
        carouselRafId = null
        val track = ctx.els.presetTrack ?: return
        val uiState = ctx.state.ui
        if (!uiState.isDraggingCarousel) return
        var distance = uiState.dragCurrentX - uiState.dragStartX
        val list = getPresets()
        if ((uiState.dragStartIndex == 0 && distance > 0.0) ||
            (uiState.dragStartIndex == list.lastIndex && distance < 0.0)
        ) {
            distance *= 0.35
        }
        val percentage = (distance / uiState.carouselWidth) * 100.0
        track.style.transform = "translate3d(${(-uiState.dragStartIndex * 100.0) + percentage}%, 0, 0)"
    }

    fun startCarouselDrag(x: Double) {
        val track = ctx.els.presetTrack ?: return
        val uiState = ctx.state.ui
        uiState.carouselWidth = getCarouselWidth()
        uiState.dragStartX = x
        uiState.dragCurrentX = x
        uiState.dragStartIndex = uiState.currentPresetIndex
        uiState.isDraggingCarousel = true
        uiState.lastCarouselDragDistance = 0.0
        track.classList.remove("snapping")
        track.classList.add("dragging")
        carouselRafId?.let {
            window.cancelAnimationFrame(it)
            carouselRafId = null
        }
    }

    fun moveCarouselDrag(x: Double) {
        if (!ctx.state.ui.isDraggingCarousel) return
        ctx.state.ui.dragCurrentX = x
        if (carouselRafId == null) {
            carouselRafId = window.requestAnimationFrame { renderCarouselDrag() }
        }
    }

    fun endCarouselDrag() {
        carouselRafId?.let {
            window.cancelAnimationFrame(it)
            carouselRafId = null
        }
        val uiState = ctx.state.ui
        if (!uiState.isDraggingCarousel) return
        uiState.isDraggingCarousel = false
        val distance = uiState.dragCurrentX - uiState.dragStartX
        uiState.lastCarouselDragDistance = abs(distance)
        val threshold = uiState.carouselWidth * 0.18
        val list = getPresets()
        if (distance < -threshold) {
            if (uiState.currentPresetIndex >= list.lastIndex) {
                nextPreset(showHint = false)
                return
            }
            if (uiState.currentPresetIndex < list.lastIndex) uiState.currentPresetIndex += 1
        } else if (distance > threshold) {
            if (uiState.currentPresetIndex <= 0) {
                prevPreset(showHint = false)
                return
            }
            if (uiState.currentPresetIndex > 0) uiState.currentPresetIndex -= 1
        }
        applyPreset(uiState.currentPresetIndex, true, true)
    }

    fun isBlockedGestureTarget(target: EventTarget?): Boolean {
        val el = DomUtils.getElementTarget(target) ?: return false
        return el.closest(blockedGestureSelector) != null
    }

    fun canStartPresetGesture(target: EventTarget?): Boolean =
        !DomUtils.hasSelectedText() && !isBlockedGestureTarget(target)

    fun canStartCarouselDrag(target: EventTarget?): Boolean {
        if (DomUtils.hasSelectedText()) return false
        val el = DomUtils.getElementTarget(target) ?: return false
        return el.closest("a, button, input, select, textarea") == null
    }

    fun attachGestureArea(element: HTMLElement) {
        val passiveOpts: dynamic = js("({ passive: true })")
        element.addEventListener("touchstart", { ev ->
            val touches = ev.asDynamic().touches
            val count = (touches?.length as? Int) ?: 0
            if (count != 1 || !canStartPresetGesture(ev.target)) {
                ctx.state.ui.isGesture = false
            } else {
                val touch = touches[0]
                val cx = (touch.clientX as? Double) ?: (touch.screenX as? Double) ?: 0.0
                val cy = (touch.clientY as? Double) ?: (touch.screenY as? Double) ?: 0.0
                ctx.state.ui.gestureStartX = cx
                ctx.state.ui.gestureStartY = cy
                ctx.state.ui.gestureStartTime = Date.now().toLong()
                ctx.state.ui.isGesture = true
            }
        }, passiveOpts)

        element.addEventListener("touchmove", { ev ->
            if (!ctx.state.ui.isGesture) return@addEventListener
            val touches = ev.asDynamic().touches
            val count = (touches?.length as? Int) ?: 0
            if (count != 1) {
                ctx.state.ui.isGesture = false
                return@addEventListener
            }
            val touch = touches[0]
            val curX = (touch.clientX as? Double) ?: (touch.screenX as? Double) ?: 0.0
            val curY = (touch.clientY as? Double) ?: (touch.screenY as? Double) ?: 0.0
            val distX = abs(curX - ctx.state.ui.gestureStartX)
            val distY = abs(curY - ctx.state.ui.gestureStartY)
            if (distY > distX && distY > 20.0) ctx.state.ui.isGesture = false
        }, passiveOpts)

        element.addEventListener("touchcancel", {
            ctx.state.ui.isGesture = false
        }, passiveOpts)

        element.addEventListener("touchend", { ev ->
            if (!ctx.state.ui.isGesture) return@addEventListener
            ctx.state.ui.isGesture = false
            if (DomUtils.hasSelectedText() || isBlockedGestureTarget(ev.target)) return@addEventListener
            val elapsed = Date.now().toLong() - ctx.state.ui.gestureStartTime
            val changed = ev.asDynamic().changedTouches
            val len = (changed?.length as? Int) ?: 0
            if (len == 0) return@addEventListener
            val touch = changed[0]
            val endX = (touch.clientX as? Double) ?: (touch.screenX as? Double) ?: 0.0
            val endY = (touch.clientY as? Double) ?: (touch.screenY as? Double) ?: 0.0
            val dx = endX - ctx.state.ui.gestureStartX
            val dy = endY - ctx.state.ui.gestureStartY
            if (elapsed > 500L || abs(dx) < 55.0 || abs(dy) > abs(dx) * 0.7) return@addEventListener
            if (dx < 0.0) nextPreset() else prevPreset()
        }, passiveOpts)

        if (DomUtils.isMobileDevice()) {
            element.addEventListener("mousedown", { ev ->
                val me = ev as MouseEvent
                if (me.button.toInt() != 0) return@addEventListener
                if (!canStartPresetGesture(me.target)) {
                    ctx.state.ui.isGesture = false
                    return@addEventListener
                }
                ctx.state.ui.gestureStartX = me.clientX.toDouble()
                ctx.state.ui.gestureStartY = me.clientY.toDouble()
                ctx.state.ui.gestureStartTime = Date.now().toLong()
                ctx.state.ui.isGesture = true
            })
            element.addEventListener("mouseup", { ev ->
                if (!ctx.state.ui.isGesture) return@addEventListener
                ctx.state.ui.isGesture = false
                if (DomUtils.hasSelectedText() || isBlockedGestureTarget(ev.target)) return@addEventListener
                val me = ev as MouseEvent
                val elapsed = Date.now().toLong() - ctx.state.ui.gestureStartTime
                val dx = me.clientX.toDouble() - ctx.state.ui.gestureStartX
                val dy = me.clientY.toDouble() - ctx.state.ui.gestureStartY
                if (elapsed > 500L || abs(dx) < 55.0 || abs(dy) > abs(dx) * 0.7) return@addEventListener
                if (dx < 0.0) nextPreset() else prevPreset()
            })
            element.addEventListener("mouseleave", { ctx.state.ui.isGesture = false })
        }
    }

    fun canUseGlobalPresetShortcut(event: KeyboardEvent): Boolean {
        if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return false
        if (event.target === ctx.els.presetWindow) return false
        val el = DomUtils.getElementTarget(event.target) ?: return true
        return el.closest(interactiveShortcutSelector) == null
    }
}
