package io.reader.dom

import io.reader.core.AppState
import io.reader.core.CoreUtils
import kotlinx.browser.window
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.Node
import org.w3c.dom.events.EventTarget

data class AppElements(
    val inputView: HTMLElement?,
    val readerView: HTMLElement?,
    val readerContent: HTMLElement?,
    val pasteArea: HTMLTextAreaElement?,
    val readBtn: HTMLButtonElement?,
    val clearBtn: HTMLButtonElement?,
    val loader: HTMLElement?,
    val loaderText: HTMLElement?,
    val toolbar: HTMLElement?,
    val backBtn: HTMLButtonElement?,
    val presetTrack: HTMLElement?,
    val presetDots: HTMLElement?,
    val presetWindow: HTMLElement?,
    val modeLight: HTMLButtonElement?,
    val modeDark: HTMLButtonElement?,
    val ttsBtn: HTMLButtonElement?,
    val ttsStopBtn: HTMLButtonElement?,
    val audioPlayerBar: HTMLElement?,
    val audioPlayPauseBtn: HTMLButtonElement?,
    val audioStopBtn: HTMLButtonElement?,
    val audioStatusText: HTMLElement?,
    val audioSpeedBtn: HTMLButtonElement?,
    val gestureHint: HTMLElement?,
    val gestureHintText: HTMLElement?,
    val gestureHintSub: HTMLElement?,
    val arrowLeft: HTMLButtonElement?,
    val arrowRight: HTMLButtonElement?,
    val progressBar: HTMLElement?,
    val statusMessage: HTMLElement?,
    val readerStatusMessage: HTMLElement?,
    val settingsSections: List<HTMLElement>,
    val settingsSectionToggles: List<HTMLElement>,
    val themeSettingsSummary: HTMLElement?,
    val voiceSelect: HTMLSelectElement?,
    val voiceRateInput: HTMLInputElement?,
    val voiceRateVal: HTMLElement?,
    val lineHeightInput: HTMLInputElement?,
    val lineHeightVal: HTMLElement?,
    val letterSpacingInput: HTMLInputElement?,
    val letterSpacingVal: HTMLElement?,
    val marginInput: HTMLInputElement?,
    val marginVal: HTMLElement?,
    val mobileFab: HTMLButtonElement?,
    val sheetBackdrop: HTMLElement?,
    val bottomSheetHandle: HTMLButtonElement?
) {
    companion object {
        fun collect(doc: Document): AppElements {
            fun el(id: String): HTMLElement? = doc.getElementById(id) as? HTMLElement
            fun btn(id: String): HTMLButtonElement? = doc.getElementById(id) as? HTMLButtonElement
            fun input(id: String): HTMLInputElement? = doc.getElementById(id) as? HTMLInputElement
            fun listOf(selector: String): List<HTMLElement> {
                val nodes = doc.querySelectorAll(selector)
                val out = ArrayList<HTMLElement>(nodes.length)
                for (i in 0 until nodes.length) {
                    (nodes.item(i) as? HTMLElement)?.let { out.add(it) }
                }
                return out
            }
            return AppElements(
                inputView = el("inputView"),
                readerView = el("readerView"),
                readerContent = el("readerContent"),
                pasteArea = doc.getElementById("pasteArea") as? HTMLTextAreaElement,
                readBtn = btn("readBtn"),
                clearBtn = btn("clearBtn"),
                loader = el("loader"),
                loaderText = doc.querySelector(".loader-text") as? HTMLElement,
                toolbar = el("toolbar"),
                backBtn = btn("backBtn"),
                presetTrack = el("presetTrack"),
                presetDots = el("presetDots"),
                presetWindow = el("presetWindow"),
                modeLight = btn("modeLight"),
                modeDark = btn("modeDark"),
                ttsBtn = btn("ttsBtn"),
                ttsStopBtn = btn("ttsStopBtn"),
                audioPlayerBar = el("audioPlayerBar"),
                audioPlayPauseBtn = btn("audioPlayPauseBtn"),
                audioStopBtn = btn("audioStopBtn"),
                audioStatusText = el("audioStatusText"),
                audioSpeedBtn = btn("audioSpeedBtn"),
                gestureHint = el("gestureHint"),
                gestureHintText = el("gestureHintText"),
                gestureHintSub = el("gestureHintSub"),
                arrowLeft = btn("arrowLeft"),
                arrowRight = btn("arrowRight"),
                progressBar = el("progressBar"),
                statusMessage = el("statusMessage"),
                readerStatusMessage = el("readerStatusMessage"),
                settingsSections = listOf("[data-settings-section]"),
                settingsSectionToggles = listOf(".settings-section-toggle"),
                themeSettingsSummary = el("themeSettingsSummary"),
                voiceSelect = doc.getElementById("voiceSelect") as? HTMLSelectElement,
                voiceRateInput = input("voiceRateInput"),
                voiceRateVal = el("voiceRateVal"),
                lineHeightInput = input("lineHeightInput"),
                lineHeightVal = el("lineHeightVal"),
                letterSpacingInput = input("letterSpacingInput"),
                letterSpacingVal = el("letterSpacingVal"),
                marginInput = input("marginInput"),
                marginVal = el("marginVal"),
                mobileFab = btn("mobileFab"),
                sheetBackdrop = el("sheetBackdrop"),
                bottomSheetHandle = btn("bottomSheetHandle")
            )
        }
    }
}

class BrowserAppContext(
    val doc: Document,
    val els: AppElements,
    val state: AppState = AppState()
) {
    var lastActiveElement: HTMLElement? = null

    init {
        state.tts.isMobile = DomUtils.isMobileDevice()
    }
}

object DomUtils {
    fun getElementTarget(target: EventTarget?): Element? {
        if (target == null) return null
        if (target is Element) return target
        if (target is Node) {
            return if (target.nodeType == Node.ELEMENT_NODE) target as? Element else target.parentElement
        }
        return null
    }

    fun getScrollTop(doc: Document): Double {
        val pageY = window.pageYOffset
        if (pageY > 0.0) return pageY
        val docTop = doc.documentElement?.scrollTop ?: 0.0
        if (docTop > 0.0) return docTop
        return doc.body?.scrollTop ?: 0.0
    }

    fun isMobileDevice(): Boolean {
        val maxTouch = (window.navigator.asDynamic().maxTouchPoints as? Int) ?: 0
        val hasTouch = maxTouch > 0 || (js("'ontouchstart' in window") as Boolean)
        if (!hasTouch) return false
        val hasHover = try { window.matchMedia("(hover: hover)").matches } catch (_: Throwable) { false }
        val hasFine = try { window.matchMedia("(pointer: fine)").matches } catch (_: Throwable) { false }
        val isCoarse = try { window.matchMedia("(pointer: coarse)").matches } catch (_: Throwable) { false }
        return CoreUtils.isMobileCapabilities(hasTouch, hasHover, hasFine, isCoarse)
    }

    fun isListenSectionOpen(ctx: BrowserAppContext): Boolean {
        val listenSection = ctx.els.settingsSections.firstOrNull {
            it.getAttribute("data-settings-section") == "listen"
        } ?: ctx.doc.querySelector("""[data-settings-section="listen"]""") as? HTMLElement
        return listenSection?.classList?.contains("is-open") == true
    }

    fun hasSelectedText(): Boolean {
        val sel = js("window.getSelection ? window.getSelection() : null") ?: return false
        val str = try { sel.toString() } catch (_: Throwable) { null }
        return !str.isNullOrBlank()
    }

    fun hasNonCollapsedSelection(): Boolean {
        val sel = js("window.getSelection ? window.getSelection() : null") ?: return false
        val isCollapsed = (sel.isCollapsed as? Boolean) ?: true
        val str = try { sel.toString() } catch (_: Throwable) { "" }
        return !isCollapsed || str.isNotEmpty()
    }

    fun clearSelection(): Boolean {
        val sel = js("window.getSelection ? window.getSelection() : null") ?: return false
        val isCollapsed = (sel.isCollapsed as? Boolean) ?: true
        if (!isCollapsed) {
            try {
                sel.removeAllRanges()
                return true
            } catch (_: Throwable) {
            }
        }
        return false
    }

    fun cancelPendingRender(ctx: BrowserAppContext, clearContent: Boolean = false) {
        ctx.state.reader.cancelPendingRender()
        if (clearContent) {
            ctx.els.readerContent?.textContent = ""
        }
    }

    fun formatFixed(value: Double, decimals: Int): String {
        return value.asDynamic().toFixed(decimals) as String
    }
}
