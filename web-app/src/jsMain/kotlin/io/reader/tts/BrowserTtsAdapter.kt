package io.reader.tts

import io.reader.core.AppConstants
import io.reader.core.CoreUtils
import io.reader.core.TtsSessionState
import kotlinx.browser.window
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLOptionElement
import org.w3c.dom.HTMLSelectElement
import kotlin.js.Date

private const val ICON_PLAY =
    """<svg class="icon" aria-hidden="true" viewBox="0 0 24 24" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"/></svg>"""
private const val ICON_PAUSE =
    """<svg class="icon" aria-hidden="true" viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="4" width="4" height="16" rx="1"/><rect x="14" y="4" width="4" height="16" rx="1"/></svg>"""

data class BrowserTtsElements(
    val doc: Document,
    val readerContent: HTMLElement?,
    val ttsBtn: HTMLButtonElement?,
    val ttsStopBtn: HTMLButtonElement?,
    val audioPlayerBar: HTMLElement?,
    val audioPlayPauseBtn: HTMLButtonElement?,
    val audioStopBtn: HTMLButtonElement?,
    val audioStatusText: HTMLElement?,
    val audioSpeedBtn: HTMLButtonElement?,
    val voiceSelect: HTMLSelectElement?,
    val voiceRateInput: HTMLInputElement?,
    val voiceRateVal: HTMLElement?
)

class BrowserSpeechEngineBridge : SpeechEngineBridge {
    private val synth: JsSpeechSynthesis? = WebSpeechSupport.getSynth()
    private var rawVoices: List<JsSpeechSynthesisVoice> = emptyList()
    // Retain a strong reference to prevent Chromium/WebKit from garbage-collecting
    // active utterances mid-speech and silently dropping onend/onboundary callbacks.
    private var activeUtterance: JsSpeechSynthesisUtterance? = null

    override val isSupported: Boolean get() = synth != null
    override val isSpeaking: Boolean get() = synth?.speaking == true

    override fun getVoices(): List<VoiceInfo> {
        val s = synth ?: return emptyList()
        val list = try {
            s.getVoices().toList()
        } catch (_: Throwable) {
            emptyList()
        }
        rawVoices = list
        return list.map { v ->
            val dv = v.asDynamic()
            VoiceInfo(
                name = (dv.name as? String).orEmpty(),
                lang = (dv.lang as? String).orEmpty(),
                voiceURI = (dv.voiceURI as? String).orEmpty(),
                isDefault = (dv.default as? Boolean) == true
            )
        }
    }

    override fun setOnVoicesChanged(callback: () -> Unit) {
        val s = synth ?: return
        try {
            s.onvoiceschanged = callback
        } catch (_: Throwable) {
        }
    }

    override fun speak(
        text: String,
        voice: VoiceInfo?,
        rate: Double,
        callbacks: SpeechUtteranceCallbacks
    ) {
        val s = synth ?: return
        val utterance = WebSpeechSupport.createUtterance(text)
        if (voice != null) {
            val matched = rawVoices.firstOrNull {
                (it.asDynamic().voiceURI as? String).orEmpty() == voice.voiceURI &&
                    (it.asDynamic().name as? String).orEmpty() == voice.name
            } ?: rawVoices.firstOrNull {
                (it.asDynamic().name as? String).orEmpty() == voice.name &&
                    (it.asDynamic().lang as? String).orEmpty() == voice.lang
            }
            if (matched != null) {
                try {
                    utterance.voice = matched
                    val mLang = (matched.asDynamic().lang as? String).orEmpty()
                    if (mLang.isNotEmpty()) utterance.lang = mLang
                } catch (_: Throwable) {
                }
            }
        }
        utterance.rate = rate
        utterance.pitch = 1.0
        utterance.onstart = { callbacks.onStart() }
        utterance.onboundary = { ev ->
            val dev = ev.asDynamic()
            val name = dev.name as? String
            val charIndex = (dev.charIndex as? Double)?.takeIf { it.isFinite() }?.toInt() ?: -1
            callbacks.onBoundary(name, charIndex)
        }
        utterance.onend = {
            if (activeUtterance === utterance) activeUtterance = null
            callbacks.onEnd()
        }
        utterance.onerror = { ev ->
            if (activeUtterance === utterance) activeUtterance = null
            val errorCode = (ev.asDynamic()?.error as? String)?.takeIf { it.isNotEmpty() } ?: "unknown"
            callbacks.onError(errorCode)
        }
        activeUtterance = utterance
        try {
            s.speak(utterance)
        } catch (err: Throwable) {
            if (activeUtterance === utterance) activeUtterance = null
            val jsName = (err.asDynamic().name as? String).orEmpty()
            val jsMsg = (err.asDynamic().message as? String) ?: err.message.orEmpty()
            throw RuntimeException("$jsName: $jsMsg", err)
        }
    }

    override fun pause() {
        synth?.pause()
    }

    override fun resume() {
        synth?.resume()
    }

    override fun cancel() {
        activeUtterance = null
        synth?.cancel()
    }
}

class BrowserTtsSchedulerBridge : TtsSchedulerBridge {
    override fun nowMs(): Long = Date.now().toLong()
    override fun setInterval(delayMs: Int, block: () -> Unit): Int = window.setInterval(block, delayMs)
    override fun clearInterval(id: Int) = window.clearInterval(id)
    override fun setTimeout(delayMs: Int, block: () -> Unit): Int = window.setTimeout(block, delayMs)
    override fun clearTimeout(id: Int) = window.clearTimeout(id)
}

class BrowserTtsDomBridge(private val els: BrowserTtsElements) : TtsDomBridge {
    private var lazyIndexer: DomTokenizer.LazyChunkIndexer? = null
    private var wordSpans: MutableList<HTMLElement?> = ArrayList()
    private var wordMeta: MutableList<WordSpanRange> = ArrayList()
    private var activeSpan: HTMLElement? = null

    override fun hasReaderContent(): Boolean = els.readerContent != null

    override fun isLazyMode(): Boolean = lazyIndexer != null

    override fun getLazyChunkEntries(): List<LazyIndexedChunk> =
        lazyIndexer?.chunkEntries?.map { LazyIndexedChunk(it.startCharOffset, it.endCharOffset, it.text) } ?: emptyList()

    override fun hasMoreLazyChunks(): Boolean = lazyIndexer?.hasMore() == true

    override fun indexNextLazyChunk(): LazyIndexedChunk? {
        val indexer = lazyIndexer ?: return null
        val entry = indexer.indexNextChunk() ?: return null
        wordSpans = indexer.wordSpans
        wordMeta = indexer.wordMeta
        return LazyIndexedChunk(entry.startCharOffset, entry.endCharOffset, entry.text)
    }

    private fun ensureWordSpan(wordIndex: Int): HTMLElement? {
        val existing = wordSpans.getOrNull(wordIndex)
        if (existing != null) return existing
        val indexer = lazyIndexer ?: return null
        val meta = wordMeta.getOrNull(wordIndex) ?: return null
        if (meta.chunkIndex < 0) return null
        indexer.tokenizeChunkIndex(meta.chunkIndex, els.doc)
        return wordSpans.getOrNull(wordIndex)
    }

    override fun prepareTokenization(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot {
        val container = els.readerContent ?: return TokenizationSnapshot(emptyList(), "")
        val indexer = lazyIndexer ?: DomTokenizer.createLazyChunkIndexer(container)
        if (indexer != null) {
            lazyIndexer = indexer
            val desired = if (targetWordIndex < 0) 0 else targetWordIndex
            indexer.indexUpToWord(desired)
            if (indexer.wordMeta.size <= desired && flushRender != null) {
                flushRender()
                indexer.indexUpToWord(desired)
            }
            wordSpans = indexer.wordSpans
            wordMeta = indexer.wordMeta
            if (indexer.wordMeta.isNotEmpty()) {
                val clamped = minOf(desired, indexer.wordMeta.lastIndex)
                ensureWordSpan(clamped)
            }
            return TokenizationSnapshot(wordMeta, "")
        }
        flushRender?.invoke()
        lazyIndexer = null
        val res = DomTokenizer.tokenizeReaderDom(container, els.doc)
        wordSpans = res.spans
        wordMeta = res.meta
        return TokenizationSnapshot(wordMeta, res.text)
    }

    override fun indexUpToWord(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot {
        val indexer = lazyIndexer ?: return TokenizationSnapshot(wordMeta, "")
        indexer.indexUpToWord(targetWordIndex)
        if (indexer.wordMeta.size <= targetWordIndex && flushRender != null) {
            flushRender()
            indexer.indexUpToWord(targetWordIndex)
        }
        wordSpans = indexer.wordSpans
        wordMeta = indexer.wordMeta
        return TokenizationSnapshot(wordMeta, "")
    }

    override fun preTokenizeChunkElement(chunkElement: Any): Boolean {
        val el = chunkElement as? Element ?: return false
        val indexer = lazyIndexer ?: run {
            val container = els.readerContent ?: return false
            DomTokenizer.createLazyChunkIndexer(container)?.also { lazyIndexer = it } ?: return false
        }
        val didWrap = indexer.tokenizeElement(el, els.doc)
        if (didWrap) {
            wordSpans = indexer.wordSpans
            wordMeta = indexer.wordMeta
        }
        return didWrap
    }

    override fun findWordIndexAtPoint(chunkElement: Any?, clientX: Double, clientY: Double): Int? {
        val el = chunkElement as? Element
        var wordEl = el?.closest(".tts-word")
        if (wordEl == null && clientX >= 0.0 && clientY >= 0.0) {
            val hit = try {
                els.doc.elementFromPoint(clientX, clientY)
            } catch (_: Throwable) {
                null
            }
            if (hit != null) {
                wordEl = hit.closest(".tts-word")
            }
        }
        val raw = wordEl?.getAttribute("data-word-idx") ?: return null
        return raw.toIntOrNull()
    }

    private fun shouldScrollSpan(span: HTMLElement): Boolean {
        val rect = span.getBoundingClientRect()
        val viewportHeight = window.innerHeight.takeIf { it > 0 }
            ?: els.doc.documentElement?.clientHeight?.takeIf { it > 0 }
            ?: 800
        return !(rect.top >= 80.0 && rect.bottom <= (viewportHeight - 100).toDouble())
    }

    private fun scrollSpanIntoView(span: HTMLElement) {
        val rate = CoreUtils.clampNumber(els.voiceRateInput?.value, 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
        val reducedMotion = try {
            window.matchMedia("(prefers-reduced-motion: reduce)").matches
        } catch (_: Throwable) {
            false
        }
        val behavior = if (rate > 1.5 || reducedMotion) "auto" else "smooth"
        try {
            val opts: dynamic = js("({})")
            opts.block = "nearest"
            opts.behavior = behavior
            span.asDynamic().scrollIntoView(opts)
        } catch (_: Throwable) {
            span.scrollIntoView()
        }
    }

    override fun highlightWord(wordIndex: Int, prevWordIndex: Int) {
        val nextSpan = ensureWordSpan(wordIndex)
        // Read geometry BEFORE mutating classList to eliminate forced synchronous layout thrashing
        val needsScroll = nextSpan?.let { shouldScrollSpan(it) } ?: false
        val prevSpan = wordSpans.getOrNull(prevWordIndex)
        if (prevSpan != null) {
            prevSpan.classList.remove("active")
        } else if (activeSpan != null && activeSpan !== nextSpan) {
            activeSpan?.classList?.remove("active")
        }
        activeSpan = nextSpan
        if (nextSpan == null) return
        nextSpan.classList.add("active")
        if (needsScroll) scrollSpanIntoView(nextSpan)
    }

    override fun clearHighlight(prevWordIndex: Int) {
        activeSpan?.classList?.remove("active")
        activeSpan = null
        wordSpans.getOrNull(prevWordIndex)?.classList?.remove("active")
    }

    override fun clearTokenization() {
        lazyIndexer = null
        wordSpans = ArrayList()
        wordMeta = ArrayList()
        activeSpan = null
    }

    override fun updatePlaybackUi(state: String, isListenOpen: Boolean) {
        val idle = state == AppConstants.STATE_IDLE
        val playing = state == AppConstants.STATE_PLAYING
        val paused = state == AppConstants.STATE_PAUSED

        els.ttsBtn?.let { btn ->
            btn.classList.toggle("active", playing || paused)
            btn.setAttribute("aria-pressed", if (playing) "true" else "false")
            when {
                playing -> {
                    btn.innerHTML = "$ICON_PAUSE Pause"
                    btn.setAttribute("aria-label", "Pause Read Aloud")
                    btn.setAttribute("title", "Pause Read Aloud")
                }
                paused -> {
                    btn.innerHTML = "$ICON_PLAY Resume"
                    btn.setAttribute("aria-label", "Resume Read Aloud")
                    btn.setAttribute("title", "Resume Read Aloud")
                }
                else -> {
                    btn.innerHTML = "$ICON_PLAY Read Aloud"
                    btn.setAttribute("aria-label", "Start Read Aloud")
                    btn.setAttribute("title", "Start Read Aloud")
                }
            }
        }
        els.ttsStopBtn?.disabled = idle
        els.audioPlayerBar?.let { bar ->
            bar.classList.toggle("active", !idle)
            bar.setAttribute("aria-hidden", if (idle) "true" else "false")
        }
        els.audioPlayPauseBtn?.let { btn ->
            btn.setAttribute("aria-pressed", if (playing) "true" else "false")
            if (playing) {
                btn.innerHTML = ICON_PAUSE
                btn.setAttribute("aria-label", "Pause narration")
                btn.setAttribute("title", "Pause narration")
            } else {
                btn.innerHTML = ICON_PLAY
                val label = if (paused) "Resume narration" else "Play narration"
                btn.setAttribute("aria-label", label)
                btn.setAttribute("title", label)
            }
        }
        els.audioStopBtn?.disabled = idle
        els.audioStatusText?.textContent = when {
            playing -> "Speaking..."
            paused -> "Paused"
            else -> "Speech Ready"
        }
        els.readerContent?.classList?.toggle("tts-interactive", playing || paused || isListenOpen)
    }

    override fun updateVoicesUi(voices: List<VoiceInfo>, selectedValue: String) {
        val select = els.voiceSelect ?: return
        select.innerHTML = ""
        val frag = els.doc.createDocumentFragment()
        for (i in voices.indices) {
            val voice = voices[i]
            val opt = els.doc.createElement("option") as HTMLOptionElement
            opt.value = voice.voiceURI.ifEmpty { i.toString() }
            opt.textContent = "${voice.name} (${voice.lang})${if (voice.isDefault) " \u2014 default" else ""}"
            frag.appendChild(opt)
        }
        select.appendChild(frag)
        if (selectedValue.isNotEmpty()) {
            select.value = selectedValue
        }
    }

    override fun getSelectedVoiceValue(): String = els.voiceSelect?.value.orEmpty()

    override fun getVoiceRateValue(): String = els.voiceRateInput?.value ?: "1.0"

    override fun setVoiceRateUi(rate: Double, label: String) {
        els.voiceRateInput?.value = rate.toString()
        els.voiceRateVal?.textContent = label
        els.audioSpeedBtn?.let { btn ->
            btn.textContent = label
            btn.setAttribute("aria-label", "Narration speed: $label")
        }
    }

    override fun getUserLanguage(): String = window.navigator.language.ifBlank { "en-US" }
}

class BrowserTtsFacade(
    val controller: TtsController,
    private val els: BrowserTtsElements
) : TtsControllerApi by controller {
    private var bound = false

    fun bindEvents() {
        if (bound) return
        bound = true
        els.ttsBtn?.addEventListener("click", { controller.togglePlayPause() })
        els.ttsStopBtn?.addEventListener("click", { controller.stopTTS() })
        els.audioPlayPauseBtn?.addEventListener("click", { controller.togglePlayPause() })
        els.audioStopBtn?.addEventListener("click", { controller.stopTTS() })
        els.audioSpeedBtn?.addEventListener("click", { controller.cycleVoiceSpeed() })
        els.voiceSelect?.addEventListener("change", { controller.selectVoice() })
        els.voiceRateInput?.let { input ->
            input.addEventListener("input", {
                val clamped = CoreUtils.clampNumber(input.value, 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
                controller.setVoiceRate(clamped)
            })
            input.addEventListener("change", {
                val clamped = CoreUtils.clampNumber(input.value, 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
                controller.onVoiceRateCommitted(clamped)
            })
        }
        if (controller.isSupported) {
            window.addEventListener("pagehide", { controller.onPageHide() })
            window.addEventListener("pageshow", { controller.onPageShow() })
            els.doc.addEventListener("visibilitychange", {
                val hidden = (els.doc.asDynamic().hidden as? Boolean) == true
                controller.onVisibilityChange(hidden)
            })
        }
    }

    companion object {
        fun create(
            session: TtsSessionState,
            els: BrowserTtsElements,
            ui: TtsUiCallbacks,
            getFlushRender: () -> (() -> Unit)?
        ): BrowserTtsFacade {
            val domBridge = BrowserTtsDomBridge(els)
            val speechBridge = BrowserSpeechEngineBridge()
            val schedulerBridge = BrowserTtsSchedulerBridge()
            val controller = TtsController(
                session = session,
                ui = ui,
                dom = domBridge,
                speech = speechBridge,
                scheduler = schedulerBridge,
                getFlushRender = getFlushRender
            )
            return BrowserTtsFacade(controller, els)
        }
    }
}
