package io.reader.app

import io.reader.core.AppConstants
import io.reader.dom.AppElements
import io.reader.dom.BrowserAppContext
import io.reader.dom.DomUtils
import io.reader.reader.ReaderController
import io.reader.settings.SettingsController
import io.reader.tts.BrowserTtsElements
import io.reader.tts.BrowserTtsFacade
import io.reader.tts.TtsCore
import io.reader.tts.TtsUiCallbacks
import io.reader.ui.UiController
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.Document

data class ReaderAppInstance(
    val context: BrowserAppContext,
    val ui: UiController,
    val tts: BrowserTtsFacade,
    val settings: SettingsController,
    val reader: ReaderController
)

object App {
    private val initializedDocuments: dynamic = js("new WeakSet()")

    private fun registerServiceWorker(doc: Document) {
        val hasSw = js("typeof navigator !== 'undefined' && 'serviceWorker' in navigator") as Boolean
        if (!hasSw) return
        val register: () -> Unit = {
            try {
                val opts: dynamic = js("({ updateViaCache: 'none' })")
                window.navigator.asDynamic().serviceWorker.register("./sw.js", opts).catch { err: dynamic ->
                    console.warn("Service worker registration failed.", err)
                }
            } catch (err: Throwable) {
                console.warn("Service worker registration failed.", err)
            }
        }
        val readyState = (doc.asDynamic().readyState as? String).orEmpty()
        if (readyState == "complete") {
            register()
        } else {
            val onceOpts: dynamic = js("({ once: true })")
            window.addEventListener("load", { register() }, onceOpts)
        }
    }

    fun init(doc: Document = document): ReaderAppInstance? {
        if ((initializedDocuments.has(doc) as Boolean)) return null
        initializedDocuments.add(doc)

        val els = AppElements.collect(doc)
        val context = BrowserAppContext(doc, els)
        val ui = UiController(context)

        val ttsUiCallbacks = object : TtsUiCallbacks {
            override fun showStatus(message: String, type: String) = ui.showStatus(message, type)
            override fun announceLive(message: String) = ui.announceLive(message)
            override fun setContainerFocusable(containerId: String, focusable: Boolean) =
                ui.setContainerFocusableById(containerId, focusable)
            override fun isListenSectionOpen(): Boolean = DomUtils.isListenSectionOpen(context)
        }

        val ttsElements = BrowserTtsElements(
            doc = doc,
            readerContent = els.readerContent,
            ttsBtn = els.ttsBtn,
            ttsStopBtn = els.ttsStopBtn,
            audioPlayerBar = els.audioPlayerBar,
            audioPlayPauseBtn = els.audioPlayPauseBtn,
            audioStopBtn = els.audioStopBtn,
            audioStatusText = els.audioStatusText,
            audioSpeedBtn = els.audioSpeedBtn,
            voiceSelect = els.voiceSelect,
            voiceRateInput = els.voiceRateInput,
            voiceRateVal = els.voiceRateVal
        )
        val tts = BrowserTtsFacade.create(
            session = context.state.tts,
            els = ttsElements,
            ui = ttsUiCallbacks,
            getFlushRender = { context.state.reader.flushRender }
        )

        lateinit var reader: ReaderController
        val settings = SettingsController(
            ctx = context,
            isMobileSheetLayout = { reader.isMobileSheetLayout() },
            onResetToolbarTimer = { reader.resetToolbarTimer() },
            onSettingsSectionToggle = { reader.syncMobileSheetHeight() }
        )
        reader = ReaderController(
            ctx = context,
            ui = ui,
            tts = tts,
            getSettings = { settings }
        )

        registerServiceWorker(doc)
        settings.bindEvents()
        reader.bindEvents()
        tts.bindEvents()

        settings.resetSettingsSections()
        settings.setMode(AppConstants.MODE_LIGHT, presetIndex = 0, resetTimer = false)
        settings.setSize("medium")
        reader.toggleClearBtn()

        els.toolbar?.let { ui.setContainerFocusable(it, false) }
        els.audioPlayerBar?.let { bar ->
            bar.setAttribute("aria-hidden", "true")
            ui.setContainerFocusable(bar, false)
        }

        settings.setLineHeight(AppConstants.DEFAULT_LINE_HEIGHT)
        settings.setLetterSpacing(AppConstants.DEFAULT_LETTER_SPACING)
        els.marginInput?.value = AppConstants.DEFAULT_MARGIN.toString()
        settings.updateMarginStyle(AppConstants.DEFAULT_MARGIN.toDouble())

        val rateText = TtsCore.formatRateLabel(AppConstants.DEFAULT_VOICE_RATE)
        els.voiceRateInput?.value = AppConstants.DEFAULT_VOICE_RATE.toString()
        els.voiceRateVal?.textContent = rateText
        els.audioSpeedBtn?.let { btn ->
            btn.textContent = rateText
            btn.setAttribute("aria-label", "Narration speed: $rateText")
        }

        tts.initVoices()
        return ReaderAppInstance(context, ui, tts, settings, reader)
    }
}
