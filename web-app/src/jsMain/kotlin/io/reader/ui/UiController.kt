package io.reader.ui

import io.reader.dom.BrowserAppContext
import kotlinx.browser.window
import org.w3c.dom.HTMLElement

class UiController(private val ctx: BrowserAppContext) {
    private var announceTimerId: Int? = null
    private var cachedLiveAnnouncer: HTMLElement? = null
    private val focusableState = HashMap<HTMLElement, Boolean>()

    private fun updateStatusTarget(target: HTMLElement?, message: String, type: String) {
        if (target == null) return
        val baseClass = if (target === ctx.els.readerStatusMessage) {
            "status-message reader-status-message"
        } else {
            "status-message"
        }
        val nextClass = if (message.isNotEmpty()) "$baseClass show $type" else baseClass
        if (target.textContent != message) target.textContent = message
        if (target.className != nextClass) target.className = nextClass
    }

    fun clearStatus() {
        ctx.state.ui.statusTimerId?.let {
            window.clearTimeout(it)
            ctx.state.ui.statusTimerId = null
        }
        updateStatusTarget(ctx.els.statusMessage, "", "info")
        updateStatusTarget(ctx.els.readerStatusMessage, "", "info")
    }

    fun showStatus(message: String, type: String = "info") {
        if (ctx.els.statusMessage == null && ctx.els.readerStatusMessage == null) return
        if (message.isEmpty()) {
            clearStatus()
            return
        }
        val isReaderActive = ctx.els.readerView?.classList?.contains("active") == true
        val activeTarget = if (isReaderActive) {
            ctx.els.readerStatusMessage ?: ctx.els.statusMessage
        } else {
            ctx.els.statusMessage ?: ctx.els.readerStatusMessage
        }
        val inactiveTarget = if (activeTarget === ctx.els.readerStatusMessage) {
            ctx.els.statusMessage
        } else {
            ctx.els.readerStatusMessage
        }
        updateStatusTarget(inactiveTarget, "", "info")
        updateStatusTarget(activeTarget, message, type)
        ctx.state.ui.statusTimerId?.let { window.clearTimeout(it) }
        ctx.state.ui.statusTimerId = window.setTimeout({ clearStatus() }, 4500)
    }

    fun showLoader(message: String = "Loading text...") {
        val loader = ctx.els.loader ?: return
        ctx.els.loaderText?.textContent = message
        loader.classList.add("active")
    }

    fun hideLoader() {
        ctx.els.loader?.classList?.remove("active")
    }

    fun announceLive(msg: String) {
        val body = ctx.doc.body ?: return
        var live = cachedLiveAnnouncer
        if (live == null || !ctx.doc.contains(live)) {
            live = ctx.doc.getElementById("liveAnnouncer") as? HTMLElement
            if (live == null) {
                live = ctx.doc.createElement("div") as HTMLElement
                live.id = "liveAnnouncer"
                live.className = "sr-only"
                live.setAttribute("aria-live", "polite")
                body.appendChild(live)
            }
            cachedLiveAnnouncer = live
        }
        announceTimerId?.let {
            window.clearTimeout(it)
            announceTimerId = null
        }
        live.textContent = ""
        val target = live
        announceTimerId = window.setTimeout({
            announceTimerId = null
            target.textContent = msg
        }, 50)
    }

    fun setContainerFocusable(container: HTMLElement?, enabled: Boolean) {
        if (container == null) return
        val hasInert = js("'inert' in container") as Boolean
        if (focusableState[container] == enabled && (!hasInert || (container.asDynamic().inert as? Boolean) == !enabled)) {
            return
        }
        focusableState[container] = enabled
        if (hasInert) {
            container.asDynamic().inert = !enabled
        }
        if (container === ctx.els.toolbar) {
            if (enabled) container.removeAttribute("aria-hidden")
            else container.setAttribute("aria-hidden", "true")
        }
        val controls = container.querySelectorAll("a[href], button, input, select, textarea, [tabindex]")
        for (i in 0 until controls.length) {
            val el = controls.item(i) as? HTMLElement ?: continue
            val saved = el.getAttribute("data-saved-tabindex")
            if (enabled) {
                if (saved != null) {
                    if (saved.isNotEmpty()) el.setAttribute("tabindex", saved)
                    else el.removeAttribute("tabindex")
                    el.removeAttribute("data-saved-tabindex")
                }
            } else {
                if (saved == null) {
                    val prev = if (el.hasAttribute("tabindex")) el.getAttribute("tabindex").orEmpty() else ""
                    el.setAttribute("data-saved-tabindex", prev)
                }
                el.setAttribute("tabindex", "-1")
            }
        }
    }

    fun setContainerFocusableById(containerId: String, enabled: Boolean) {
        val el = when (containerId) {
            "toolbar" -> ctx.els.toolbar
            "audioPlayerBar" -> ctx.els.audioPlayerBar
            else -> ctx.doc.getElementById(containerId) as? HTMLElement
        }
        setContainerFocusable(el, enabled)
    }
}
