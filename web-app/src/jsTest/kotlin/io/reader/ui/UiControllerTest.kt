package io.reader.ui

import io.reader.dom.AppElements
import io.reader.dom.BrowserAppContext
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiControllerTest {

    private fun withUiFixture(block: (UiController, BrowserAppContext, HTMLElement) -> Unit) {
        val root = document.createElement("div") as HTMLElement
        root.innerHTML = """
            <div id="inputView">
                <div id="statusMessage" class="status-message"></div>
            </div>
            <div id="readerView">
                <div id="toolbar">
                    <button id="tbBtnDefault">Default</button>
                    <div id="tbCustomTab" tabindex="0">Custom</div>
                </div>
                <div id="readerStatusMessage" class="status-message reader-status-message"></div>
                <div id="audioPlayerBar">
                    <button id="audioPlayPauseBtn">Play</button>
                </div>
            </div>
            <div id="loader"><span class="loader-text">Loading...</span></div>
        """.trimIndent()
        document.body!!.appendChild(root)
        val ctx = BrowserAppContext(document, AppElements.collect(document))
        val ui = UiController(ctx)
        try {
            block(ui, ctx, root)
        } finally {
            ui.clearStatus()
            document.getElementById("liveAnnouncer")?.remove()
            root.remove()
        }
    }

    @Test
    fun singleStatusBannerRoutesToActiveViewAndClearsInactiveBanner() {
        withUiFixture { ui, ctx, _ ->
            // Input view active -> routes to #statusMessage
            ui.showStatus("Paste error", "error")
            assertEquals("Paste error", ctx.els.statusMessage!!.textContent)
            assertTrue(ctx.els.statusMessage!!.className.contains("show error"))
            assertEquals("", ctx.els.readerStatusMessage!!.textContent)

            // Switch to reader view active -> routes to #readerStatusMessage and clears input banner
            ctx.els.readerView!!.classList.add("active")
            ui.showStatus("TTS failed", "error")
            assertEquals("TTS failed", ctx.els.readerStatusMessage!!.textContent)
            assertTrue(ctx.els.readerStatusMessage!!.className.contains("show error"))
            assertEquals("", ctx.els.statusMessage!!.textContent)
            assertFalse(ctx.els.statusMessage!!.className.contains("show"))

            // Empty message clears both banners
            ui.showStatus("")
            assertEquals("", ctx.els.readerStatusMessage!!.textContent)
            assertFalse(ctx.els.readerStatusMessage!!.className.contains("show"))
        }
    }

    @Test
    fun setContainerFocusablePreservesAndRestoresOriginalTabindexAndAriaHidden() {
        withUiFixture { ui, ctx, _ ->
            val toolbar = ctx.els.toolbar!!
            val defaultBtn = document.getElementById("tbBtnDefault") as HTMLElement
            val customTab = document.getElementById("tbCustomTab") as HTMLElement

            // Disable toolbar focusability
            ui.setContainerFocusable(toolbar, false)
            assertEquals("true", toolbar.getAttribute("aria-hidden"))
            assertEquals("-1", defaultBtn.getAttribute("tabindex"))
            assertEquals("-1", customTab.getAttribute("tabindex"))
            assertEquals("", defaultBtn.getAttribute("data-saved-tabindex"))
            assertEquals("0", customTab.getAttribute("data-saved-tabindex"))

            // Re-enable toolbar focusability -> restores original tabindex attributes cleanly
            ui.setContainerFocusable(toolbar, true)
            assertNull(toolbar.getAttribute("aria-hidden"))
            assertNull(defaultBtn.getAttribute("tabindex"))
            assertEquals("0", customTab.getAttribute("tabindex"))
            assertNull(defaultBtn.getAttribute("data-saved-tabindex"))
            assertNull(customTab.getAttribute("data-saved-tabindex"))
        }
    }

    @Test
    fun loaderAndSingleLiveAnnouncerLifecycle() {
        withUiFixture { ui, ctx, _ ->
            ui.showLoader("Preparing reader...")
            assertTrue(ctx.els.loader!!.classList.contains("active"))
            assertEquals("Preparing reader...", ctx.els.loaderText!!.textContent)

            ui.hideLoader()
            assertFalse(ctx.els.loader!!.classList.contains("active"))

            ui.announceLive("First announcement")
            ui.announceLive("Second announcement")
            val announcers = document.querySelectorAll("#liveAnnouncer")
            assertEquals(1, announcers.length, "Should reuse a single #liveAnnouncer element")
            val announcer = assertNotNull(announcers.item(0) as? HTMLElement)
            assertEquals("polite", announcer.getAttribute("aria-live"))
        }
    }
}
