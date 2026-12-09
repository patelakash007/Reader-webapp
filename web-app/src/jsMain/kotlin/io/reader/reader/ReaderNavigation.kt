package io.reader.reader

import io.reader.dom.BrowserAppContext
import io.reader.settings.SettingsController
import io.reader.ui.UiController
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.EventTarget
import org.w3c.dom.events.KeyboardEvent
import kotlin.math.roundToInt

class ReaderNavigation(
    private val ctx: BrowserAppContext,
    private val ui: UiController,
    private val getSettings: () -> SettingsController,
    private val resetToolbarTimer: () -> Unit
) {
    private var sheetFocusTrapListener: ((Event) -> Unit)? = null
    private var sheetFocusTrapTarget: EventTarget? = null

    private val focusableSelector = listOf(
        """button:not([disabled]):not([tabindex="-1"])""",
        """[href]:not([tabindex="-1"])""",
        """input:not([disabled]):not([tabindex="-1"])""",
        """select:not([disabled]):not([tabindex="-1"])""",
        """textarea:not([disabled]):not([tabindex="-1"])""",
        """[tabindex]:not([tabindex="-1"])"""
    ).joinToString(", ")

    fun isElementVisible(el: HTMLElement?): Boolean {
        if (el == null) return false
        if (el.hidden) return false
        if (el.closest("[hidden]") != null) return false
        try {
            val style = window.getComputedStyle(el)
            if (style.display == "none" || style.visibility == "hidden") return false
            if (style.position == "fixed") {
                val rect = el.getBoundingClientRect()
                return rect.width > 0.0 || rect.height > 0.0
            }
        } catch (_: Throwable) {
        }
        return el.offsetParent != null
    }

    fun getSheetFocusables(): List<HTMLElement> {
        val toolbar = ctx.els.toolbar ?: return emptyList()
        val nodes = toolbar.querySelectorAll(focusableSelector)
        val focusables = ArrayList<HTMLElement>(nodes.length + 1)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? HTMLElement ?: continue
            if (isElementVisible(el)) focusables.add(el)
        }
        val fab = ctx.els.mobileFab
        if (fab != null &&
            fab.classList.contains("active") &&
            !fab.disabled &&
            isElementVisible(fab) &&
            focusables.none { it === fab }
        ) {
            focusables.add(fab)
        }
        return focusables
    }

    fun isMobileSheetLayout(): Boolean {
        return try {
            window.matchMedia("(max-width: 640px)").matches
        } catch (_: Throwable) {
            window.innerWidth <= 640
        }
    }

    fun syncMobileSheetHeight() {
        val rootStyle = (ctx.doc.documentElement as? HTMLElement)?.style ?: return
        fun applyHeight() {
            val toolbar = ctx.els.toolbar
            if (!isMobileSheetLayout() || toolbar == null || !toolbar.classList.contains("expanded")) {
                rootStyle.removeProperty("--mobile-sheet-height")
                return
            }
            val h = toolbar.getBoundingClientRect().height
            if (h > 0.0) {
                rootStyle.setProperty("--mobile-sheet-height", "${h.roundToInt()}px")
            }
        }
        applyHeight()
        window.requestAnimationFrame { applyHeight() }
    }

    private fun stripMobileSheetOverlayState() {
        (ctx.doc.documentElement as? HTMLElement)?.style?.removeProperty("--mobile-sheet-height")
        ctx.els.toolbar?.let { toolbar ->
            toolbar.classList.remove("expanded")
            toolbar.removeAttribute("aria-modal")
            toolbar.removeAttribute("role")
            toolbar.removeAttribute("aria-label")
        }
        val listener = sheetFocusTrapListener
        val target = sheetFocusTrapTarget
        if (listener != null && target != null) {
            target.removeEventListener("keydown", listener)
            sheetFocusTrapListener = null
            sheetFocusTrapTarget = null
        }
        ctx.els.sheetBackdrop?.classList?.remove("show")
        ctx.doc.body?.classList?.remove("mobile-sheet-active")
        ctx.els.mobileFab?.let { fab ->
            fab.classList.remove("active")
            fab.setAttribute("aria-label", "Open Reading Settings")
            fab.setAttribute("aria-expanded", "false")
        }
    }

    fun toggleMobileSheet() {
        val toolbar = ctx.els.toolbar ?: return
        if (toolbar.classList.contains("expanded")) collapseMobileSheet() else expandMobileSheet()
    }

    fun expandMobileSheet() {
        ctx.lastActiveElement = ctx.doc.activeElement as? HTMLElement
        ctx.state.ui.toolbarTimerId?.let {
            window.clearTimeout(it)
            ctx.state.ui.toolbarTimerId = null
        }
        ctx.els.toolbar?.let { toolbar ->
            toolbar.classList.remove("hidden-bar")
            toolbar.classList.add("expanded")
            toolbar.setAttribute("role", "dialog")
            toolbar.setAttribute("aria-modal", "true")
            toolbar.setAttribute("aria-label", "Reading Settings")
        }
        ctx.els.sheetBackdrop?.classList?.add("show")
        ui.setContainerFocusable(ctx.els.toolbar, true)
        if (isMobileSheetLayout()) {
            ctx.doc.body?.classList?.add("mobile-sheet-active")
            ctx.els.toolbar?.scrollTop = 0.0
        }
        ctx.els.mobileFab?.let { fab ->
            fab.classList.add("active")
            fab.setAttribute("aria-label", "Close Reading Settings")
            fab.setAttribute("aria-expanded", "true")
        }
        syncMobileSheetHeight()

        val focusables = getSheetFocusables()
        if (focusables.isNotEmpty()) {
            try {
                focusables[0].focus()
            } catch (_: Throwable) {
            }
        }

        if (sheetFocusTrapListener == null) {
            val listener: (Event) -> Unit = { event ->
                val toolbar = ctx.els.toolbar
                val ke = event as? KeyboardEvent
                if (toolbar != null && toolbar.classList.contains("expanded") && ke != null && ke.key == "Tab") {
                    val list = getSheetFocusables()
                    if (list.isNotEmpty()) {
                        val active = ctx.doc.activeElement as? HTMLElement
                        val currentIdx = list.indexOfFirst { it === active }
                        ke.preventDefault()
                        val nextIdx = if (ke.shiftKey) {
                            if (currentIdx <= 0) list.lastIndex else currentIdx - 1
                        } else {
                            if (currentIdx == -1 || currentIdx >= list.lastIndex) 0 else currentIdx + 1
                        }
                        list[nextIdx].focus()
                    }
                }
            }
            ctx.doc.addEventListener("keydown", listener)
            sheetFocusTrapListener = listener
            sheetFocusTrapTarget = ctx.doc
        }
    }

    fun collapseMobileSheet() {
        stripMobileSheetOverlayState()
        ui.setContainerFocusable(ctx.els.toolbar, false)
        ctx.els.toolbar?.scrollTop = 0.0
        ctx.els.mobileFab?.let { fab ->
            val prev = ctx.lastActiveElement
            val targetFocus = if (
                prev != null &&
                prev !== ctx.doc.body &&
                ctx.doc.contains(prev) &&
                ctx.els.toolbar?.contains(prev) != true &&
                isElementVisible(prev) &&
                !prev.matches(":disabled") &&
                prev.closest("[inert], [aria-hidden=\"true\"]") == null
            ) {
                prev
            } else {
                fab
            }
            try {
                targetFocus.focus()
            } catch (_: Throwable) {
            }
        }
        ctx.lastActiveElement = null
        getSettings().resetSettingsSections()
    }

    fun syncLayoutOnResize() {
        if (ctx.els.readerView?.classList?.contains("active") != true) return
        val toolbar = ctx.els.toolbar
        if (!isMobileSheetLayout()) {
            if (toolbar != null && toolbar.classList.contains("expanded")) {
                stripMobileSheetOverlayState()
                ctx.lastActiveElement = null
                resetToolbarTimer()
            } else if (toolbar != null && !toolbar.classList.contains("hidden-bar")) {
                ui.setContainerFocusable(toolbar, true)
                resetToolbarTimer()
            }
            return
        }
        ctx.state.ui.toolbarTimerId?.let {
            window.clearTimeout(it)
            ctx.state.ui.toolbarTimerId = null
        }
        if (toolbar != null) {
            toolbar.classList.remove("hidden-bar")
            ui.setContainerFocusable(toolbar, toolbar.classList.contains("expanded"))
            syncMobileSheetHeight()
        }
    }
}
