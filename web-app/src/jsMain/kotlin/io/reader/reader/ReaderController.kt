package io.reader.reader

import io.reader.core.CoreUtils
import io.reader.dom.BrowserAppContext
import io.reader.dom.DomUtils
import io.reader.markdown.MarkdownParser
import io.reader.settings.SettingsController
import io.reader.tts.TtsControllerApi
import io.reader.ui.UiController
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.Node
import org.w3c.dom.events.EventTarget
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent
import kotlin.math.max
import kotlin.math.min

class ReaderController(
    private val ctx: BrowserAppContext,
    private val ui: UiController,
    private val tts: TtsControllerApi,
    private val getSettings: () -> SettingsController
) {
    private var initialized = false
    private var scrollProgressPending = false
    private var isPointerOverToolbar = false

    val renderer: ReaderRenderer = ReaderRenderer(ctx, ui, tts)
    val navigation: ReaderNavigation = ReaderNavigation(
        ctx = ctx,
        ui = ui,
        getSettings = getSettings,
        resetToolbarTimer = { resetToolbarTimer() }
    )

    fun isMobileSheetLayout(): Boolean = navigation.isMobileSheetLayout()
    fun syncMobileSheetHeight() = navigation.syncMobileSheetHeight()

    fun resetToolbarTimer() {
        if (ctx.els.readerView?.classList?.contains("active") != true) return
        val toolbar = ctx.els.toolbar ?: return
        if (navigation.isMobileSheetLayout()) {
            isPointerOverToolbar = false
            ctx.state.ui.toolbarTimerId?.let {
                window.clearTimeout(it)
                ctx.state.ui.toolbarTimerId = null
            }
            ui.setContainerFocusable(toolbar, toolbar.classList.contains("expanded"))
            return
        }
        toolbar.classList.remove("hidden-bar")
        ui.setContainerFocusable(toolbar, true)
        ctx.state.ui.toolbarTimerId?.let {
            window.clearTimeout(it)
            ctx.state.ui.toolbarTimerId = null
        }
        if (isPointerOverToolbar) return
        ctx.state.ui.toolbarTimerId = window.setTimeout({
            ctx.state.ui.toolbarTimerId = null
            if (isPointerOverToolbar) return@setTimeout
            if (navigation.isMobileSheetLayout() || ctx.els.readerView?.classList?.contains("active") != true) {
                return@setTimeout
            }
            val active = ctx.doc.activeElement
            if (active != null && toolbar.contains(active)) return@setTimeout
            toolbar.classList.add("hidden-bar")
            ui.setContainerFocusable(toolbar, false)
        }, 3500)
    }

    private fun updateMarginOnResize() {
        val input = ctx.els.marginInput ?: return
        getSettings().updateMarginStyle(input.value)
    }

    private fun isClickToSpeakEnabled(): Boolean {
        if (!tts.isSupported) return false
        return tts.isSpeaking || DomUtils.isListenSectionOpen(ctx)
    }

    fun enterReader() {
        isPointerOverToolbar = false
        ctx.els.inputView?.classList?.add("hidden")
        ctx.els.readerView?.classList?.add("active")
        ctx.els.backBtn?.classList?.add("show")
        ctx.els.toolbar?.classList?.remove("hidden-bar", "expanded")
        ctx.els.sheetBackdrop?.classList?.remove("show")
        ctx.doc.body?.classList?.remove("mobile-sheet-active")
        ctx.els.mobileFab?.let { fab ->
            fab.classList.add("reader-active")
            fab.classList.remove("active")
            fab.setAttribute("aria-expanded", "false")
            fab.setAttribute("aria-label", "Open Reading Settings")
        }
        getSettings().resetSettingsSections()
        resetToolbarTimer()
        window.scrollTo(0.0, 0.0)
        ctx.els.readerContent?.let { content ->
            try {
                val opts: dynamic = js("({ preventScroll: true })")
                content.asDynamic().focus(opts)
            } catch (_: Throwable) {
                try {
                    content.focus()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun goBack() {
        isPointerOverToolbar = false
        ctx.state.ui.toolbarTimerId?.let {
            window.clearTimeout(it)
            ctx.state.ui.toolbarTimerId = null
        }
        DomUtils.cancelPendingRender(ctx, clearContent = true)
        tts.stopTTS()
        tts.invalidateTokenization()
        if (ctx.els.toolbar?.classList?.contains("expanded") == true) {
            navigation.collapseMobileSheet()
        }
        ui.hideLoader()
        ctx.els.readerView?.classList?.remove("active")
        ctx.els.inputView?.classList?.remove("hidden")
        ctx.els.backBtn?.classList?.remove("show")
        ctx.els.toolbar?.let { toolbar ->
            toolbar.classList.add("hidden-bar")
            toolbar.classList.remove("expanded")
        }
        ctx.els.sheetBackdrop?.classList?.remove("show")
        ctx.doc.body?.classList?.remove("mobile-sheet-active")
        ctx.els.mobileFab?.let { fab ->
            fab.classList.remove("active", "reader-active")
            fab.setAttribute("aria-expanded", "false")
            fab.setAttribute("aria-label", "Open Reading Settings")
        }
        getSettings().resetSettingsSections()
        ui.setContainerFocusable(ctx.els.toolbar, false)
        ctx.els.pasteArea?.let { area ->
            if (ctx.state.ui.currentText.isNotEmpty() && area.value != ctx.state.ui.currentText) {
                area.value = ctx.state.ui.currentText
            }
        }
        toggleClearBtn()
        ctx.els.progressBar?.style?.transform = "scaleX(0)"
        try {
            ctx.els.pasteArea?.focus()
        } catch (_: Throwable) {
        }
    }

    fun loadTextFlow(text: String) {
        if (!CoreUtils.hasTextContent(text)) {
            ui.showStatus("Please paste text first.", "error")
            return
        }
        val safeText = try {
            MarkdownParser.enforceExtractedTextLimit(text, "pasted text")
        } catch (err: Throwable) {
            ui.showStatus(CoreUtils.formatError(err), "error")
            return
        }
        ui.clearStatus()
        ctx.state.ui.currentText = safeText
        renderer.renderTextAsync(safeText, ::enterReader)
    }

    fun loadFromPaste() {
        val area = ctx.els.pasteArea ?: return
        DomUtils.cancelPendingRender(ctx)
        ui.hideLoader()
        loadTextFlow(area.value)
    }

    fun toggleClearBtn() {
        val clearBtn = ctx.els.clearBtn ?: return
        val area = ctx.els.pasteArea ?: return
        clearBtn.style.display = if (CoreUtils.hasTextContent(area.value)) "inline-flex" else "none"
    }

    fun clearText() {
        DomUtils.cancelPendingRender(ctx, clearContent = true)
        tts.invalidateTokenization()
        ui.hideLoader()
        ctx.state.ui.currentText = ""
        ctx.els.pasteArea?.value = ""
        toggleClearBtn()
        ui.showStatus("Text cleared.", "success")
    }

    private fun setInputProgress() {
        val rv = ctx.els.readerView ?: return
        val bar = ctx.els.progressBar ?: return
        if (!rv.classList.contains("active") || scrollProgressPending) return
        scrollProgressPending = true
        window.requestAnimationFrame {
            scrollProgressPending = false
            if (!rv.classList.contains("active")) return@requestAnimationFrame
            val winScroll = DomUtils.getScrollTop(ctx.doc)
            val docEl = ctx.doc.documentElement
            val docHeight = docEl?.scrollHeight?.toDouble() ?: 0.0
            val clientHeight = docEl?.clientHeight?.toDouble() ?: 0.0
            val height = docHeight - clientHeight
            val ratio = if (height > 0.0) min(1.0, max(0.0, winScroll / height)) else 0.0
            bar.style.transform = "scaleX($ratio)"
        }
    }

    private fun shouldRevealToolbarOnTap(target: EventTarget?): Boolean {
        val rv = ctx.els.readerView ?: return false
        val toolbar = ctx.els.toolbar ?: return false
        if (!rv.classList.contains("active")) return false
        val node = target as? Node
        if (node != null) {
            if (toolbar.contains(node)) return false
            if (ctx.els.backBtn?.contains(node) == true) return false
            if (ctx.els.mobileFab?.contains(node) == true) return false
            if (ctx.els.sheetBackdrop?.contains(node) == true) return false
            if (ctx.els.audioPlayerBar?.contains(node) == true) return false
        }
        if (DomUtils.hasNonCollapsedSelection()) return false
        val el = DomUtils.getElementTarget(target)
        if (el?.closest("""a[href^="#"]""") != null) return false
        if (isClickToSpeakEnabled() && node != null && ctx.els.readerContent?.contains(node) == true) {
            return false
        }
        return true
    }

    fun bindEvents() {
        if (initialized) return
        initialized = true

        val passiveOpts: dynamic = js("({ passive: true })")
        ctx.els.readBtn?.addEventListener("click", { loadFromPaste() })
        ctx.els.clearBtn?.addEventListener("click", { clearText() })
        ctx.els.backBtn?.addEventListener("click", { goBack() })

        ctx.els.readerContent?.let { content ->
            content.addEventListener("click", { ev ->
                val target = DomUtils.getElementTarget(ev.target) ?: return@addEventListener
                val anchor = target.closest("""a[href^="#"]""")
                if (anchor != null) {
                    val rawHash = anchor.getAttribute("href").orEmpty()
                    if (rawHash.length > 1) {
                        val encodedId = rawHash.substring(1)
                        val targetId = try {
                            js("decodeURIComponent")(encodedId) as String
                        } catch (_: Throwable) {
                            encodedId
                        }
                        if (ctx.doc.getElementById(targetId) == null) {
                            ctx.state.reader.flushRender?.invoke()
                        }
                    }
                    return@addEventListener
                }
                if (!isClickToSpeakEnabled()) return@addEventListener
                if (DomUtils.hasNonCollapsedSelection()) return@addEventListener
                if (target.closest("a, button") != null) return@addEventListener
                val me = ev as? MouseEvent
                val cx = me?.clientX?.toDouble() ?: -1.0
                val cy = me?.clientY?.toDouble() ?: -1.0
                val idx = tts.findOrTokenizeWordIndexAtPoint(target, cx, cy) ?: return@addEventListener
                tts.startSpeech(idx)
            })
            content.addEventListener("pointerover", { ev ->
                if (!isClickToSpeakEnabled()) return@addEventListener
                val target = DomUtils.getElementTarget(ev.target) ?: return@addEventListener
                tts.preTokenizeChunkElement(target)
            }, passiveOpts)
        }

        ctx.els.pasteArea?.addEventListener("input", {
            toggleClearBtn()
            ui.clearStatus()
        })

        ctx.els.toolbar?.let { toolbar ->
            toolbar.addEventListener("click", { resetToolbarTimer() })
            toolbar.addEventListener("touchstart", { resetToolbarTimer() }, passiveOpts)
            toolbar.addEventListener("touchmove", { resetToolbarTimer() }, passiveOpts)
            toolbar.addEventListener("mouseenter", {
                isPointerOverToolbar = true
                ctx.state.ui.toolbarTimerId?.let {
                    window.clearTimeout(it)
                    ctx.state.ui.toolbarTimerId = null
                }
            })
            toolbar.addEventListener("mouseleave", {
                isPointerOverToolbar = false
                resetToolbarTimer()
            })
            toolbar.addEventListener("focusin", {
                ctx.state.ui.toolbarTimerId?.let {
                    window.clearTimeout(it)
                    ctx.state.ui.toolbarTimerId = null
                }
            })
            toolbar.addEventListener("focusout", { resetToolbarTimer() })
        }

        ctx.doc.addEventListener("click", { ev ->
            if (shouldRevealToolbarOnTap(ev.target)) resetToolbarTimer()
        })
        ctx.doc.addEventListener("mousemove", { ev ->
            val me = ev as? MouseEvent ?: return@addEventListener
            val toolbar = ctx.els.toolbar ?: return@addEventListener
            val rv = ctx.els.readerView ?: return@addEventListener
            if (me.clientY <= 80 &&
                toolbar.classList.contains("hidden-bar") &&
                rv.classList.contains("active") &&
                !navigation.isMobileSheetLayout()
            ) {
                resetToolbarTimer()
            }
        }, passiveOpts)

        ctx.doc.addEventListener("keydown", { ev ->
            val rv = ctx.els.readerView ?: return@addEventListener
            if (!rv.classList.contains("active")) return@addEventListener
            val ke = ev as? KeyboardEvent ?: return@addEventListener

            if (ke.key == "Tab" &&
                ctx.els.toolbar?.classList?.contains("hidden-bar") == true &&
                !navigation.isMobileSheetLayout()
            ) {
                resetToolbarTimer()
            }

            if (ke.key == "Escape") {
                if (ctx.els.toolbar?.classList?.contains("expanded") == true) {
                    navigation.collapseMobileSheet()
                    return@addEventListener
                }
                val activeEl = ctx.doc.activeElement as? HTMLElement
                val isToolbarFormControl = activeEl != null &&
                    ctx.els.toolbar?.contains(activeEl) == true &&
                    activeEl.matches("input, select, textarea")
                if (isToolbarFormControl) {
                    activeEl.blur()
                    return@addEventListener
                }
                if (DomUtils.clearSelection()) {
                    return@addEventListener
                }
                goBack()
                return@addEventListener
            }

            val settings = getSettings()
            if (ke.key == "ArrowRight" && settings.carousel.canUseGlobalPresetShortcut(ke)) {
                ke.preventDefault()
                settings.carousel.nextPreset()
            } else if (ke.key == "ArrowLeft" && settings.carousel.canUseGlobalPresetShortcut(ke)) {
                ke.preventDefault()
                settings.carousel.prevPreset()
            }
        })

        ctx.els.mobileFab?.addEventListener("click", { navigation.toggleMobileSheet() })
        ctx.els.sheetBackdrop?.addEventListener("click", { navigation.collapseMobileSheet() })
        ctx.els.bottomSheetHandle?.addEventListener("click", { navigation.collapseMobileSheet() })

        window.addEventListener("scroll", { setInputProgress() }, passiveOpts)
        window.addEventListener("resize", {
            updateMarginOnResize()
            navigation.syncLayoutOnResize()
        })
    }
}
