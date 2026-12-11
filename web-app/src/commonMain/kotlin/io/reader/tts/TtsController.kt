package io.reader.tts

import io.reader.core.AppConstants
import io.reader.core.CoreUtils
import io.reader.core.TtsSessionState
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class TtsController(
    val session: TtsSessionState,
    private val ui: TtsUiCallbacks,
    private val dom: TtsDomBridge,
    private val speech: SpeechEngineBridge,
    private val scheduler: TtsSchedulerBridge,
    private val getFlushRender: () -> (() -> Unit)?
) : TtsControllerApi {
    private var voices: List<VoiceInfo> = emptyList()
    private var wordMeta: List<WordSpanRange> = emptyList()
    private var chunks: MutableList<TextChunk> = ArrayList()
    private var queuedChunkCount: Int = 0
    private var voicePollTimerId: Int? = null

    init {
        session.supported = speech.isSupported
    }

    override val isSupported: Boolean get() = session.supported
    override val isSpeaking: Boolean get() = session.isSpeaking
    override val state: String get() = session.state

    fun getVoices(): List<VoiceInfo> = voices
    fun getWordMeta(): List<WordSpanRange> = wordMeta
    fun getChunks(): List<TextChunk> = chunks

    private fun clearPageHideTimer() {
        session.pageHideTimerId?.let {
            scheduler.clearTimeout(it)
            session.pageHideTimerId = null
        }
    }

    private fun stopEstimateTimer() {
        session.estimateTimerId?.let {
            scheduler.clearInterval(it)
            session.estimateTimerId = null
        }
    }

    private fun stopKeepAliveTimer() {
        session.keepAliveTimerId?.let {
            scheduler.clearInterval(it)
            session.keepAliveTimerId = null
        }
    }

    private fun clearHighlight() {
        dom.clearHighlight(session.currentWordIndex)
        session.currentWordIndex = -1
    }

    private fun activateWordIndex(index: Int, prevIndex: Int) {
        session.currentWordIndex = index
        dom.highlightWord(index, prevIndex)
    }

    fun highlightAtIndex(absIndex: Int) {
        if (wordMeta.isEmpty()) return
        val curr = session.currentWordIndex
        val index = TtsCore.findWordIndexByChar(wordMeta, absIndex, curr)
        if (index == -1 || index == curr) return
        activateWordIndex(index, curr)
    }

    private fun syncFromSnapshot(snapshot: TokenizationSnapshot) {
        wordMeta = snapshot.words
        session.fullSpokenText = snapshot.fullText
    }

    private fun hasSpokenContent(): Boolean {
        if (wordMeta.isEmpty()) return false
        if (session.fullSpokenText.isNotEmpty()) return true
        return dom.isLazyMode() && dom.getLazyChunkEntries().any { !it.text.isNullOrEmpty() }
    }

    private fun appendNextLazyChunkToSpeech(): Boolean {
        if (!dom.isLazyMode()) return false
        while (true) {
            val entries = dom.getLazyChunkEntries()
            val entry: LazyIndexedChunk = if (queuedChunkCount < entries.size) {
                val existing = entries[queuedChunkCount]
                queuedChunkCount += 1
                existing
            } else {
                if (!dom.hasMoreLazyChunks()) {
                    getFlushRender()?.invoke()
                }
                if (!dom.hasMoreLazyChunks()) return false
                val next = dom.indexNextLazyChunk() ?: return false
                val updatedEntries = dom.getLazyChunkEntries()
                queuedChunkCount = updatedEntries.size
                // Refresh wordMeta (and fullSpokenText when chunk text isn't carried inline)
                val refreshed = dom.indexUpToWord(max(0, wordMeta.size - 1), getFlushRender())
                syncFromSnapshot(refreshed)
                next
            }
            val raw: String = if (entry.text != null) {
                entry.text
            } else {
                val fullText = session.fullSpokenText
                if (entry.startCharOffset >= fullText.length) continue
                val safeEnd = min(entry.endCharOffset, fullText.length)
                if (safeEnd <= entry.startCharOffset) continue
                fullText.substring(entry.startCharOffset, safeEnd)
            }
            var trimStart = 0
            while (trimStart < raw.length && TtsCore.isWhitespaceAt(raw, trimStart)) trimStart += 1
            if (trimStart >= raw.length) continue
            val newChunks = TtsCore.chunkText(raw.substring(trimStart), entry.startCharOffset + trimStart)
            if (newChunks.isNotEmpty()) {
                chunks.addAll(newChunks)
                return true
            }
        }
    }

    private fun getSelectedVoice(): VoiceInfo? {
        if (voices.isEmpty()) return null
        val value = dom.getSelectedVoiceValue()
        voices.firstOrNull { it.voiceURI == value }?.let { return it }
        value.toIntOrNull()?.let { idx ->
            if (idx in voices.indices) return voices[idx]
        }
        return voices.firstOrNull()
    }

    fun populateVoices() {
        if (!session.supported) return
        val raw = speech.getVoices()
        if (raw.isEmpty()) return
        val sorted = TtsCore.deduplicateAndSortVoices(raw)
        val signature = sorted.joinToString(";") { "${it.voiceURI.ifEmpty { it.name }}|${it.lang}" }
        if (signature.isNotEmpty() && signature == session.voicesSignature) return
        session.voicesSignature = signature
        voices = sorted
        voicePollTimerId?.let {
            scheduler.clearInterval(it)
            voicePollTimerId = null
        }
        val prev = dom.getSelectedVoiceValue()
        val selectedIndex = TtsCore.resolveVoiceIndex(voices, prev, dom.getUserLanguage())
        val selectedValue = if (selectedIndex >= 0) {
            voices[selectedIndex].voiceURI.ifEmpty { selectedIndex.toString() }
        } else {
            ""
        }
        dom.updateVoicesUi(voices, selectedValue)
    }

    override fun initVoices() {
        if (!session.supported) return
        populateVoices()
        speech.setOnVoicesChanged { populateVoices() }
        if (voices.isEmpty()) {
            var elapsed = 0
            voicePollTimerId?.let { scheduler.clearInterval(it) }
            voicePollTimerId = scheduler.setInterval(AppConstants.VOICE_POLL_MS) {
                elapsed += AppConstants.VOICE_POLL_MS
                populateVoices()
                if (voices.isNotEmpty() || elapsed >= AppConstants.VOICE_POLL_TIMEOUT) {
                    voicePollTimerId?.let { scheduler.clearInterval(it) }
                    voicePollTimerId = null
                }
            }
        }
    }

    private fun setState(nextState: String) {
        session.state = nextState
        val playing = nextState == AppConstants.STATE_PLAYING
        val paused = nextState == AppConstants.STATE_PAUSED
        val idle = nextState == AppConstants.STATE_IDLE
        session.isSpeaking = playing || paused
        session.pausedAt = if (paused) (if (session.pausedAt != 0L) session.pausedAt else scheduler.nowMs()) else 0L
        dom.updatePlaybackUi(nextState, ui.isListenSectionOpen())
        ui.setContainerFocusable("audioPlayerBar", !idle)
    }

    private fun startEstimateTimer(chunk: TextChunk, generation: Int) {
        stopEstimateTimer()
        if (wordMeta.isEmpty()) return
        val rate = CoreUtils.clampNumber(dom.getVoiceRateValue(), 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
        val startingChunkIndex = session.chunkIndex
        val firstWord = TtsCore.findFirstWordEndingAfter(wordMeta, chunk.startOffset)
        val chunkFirstWordIndex = if (firstWord == -1) wordMeta.lastIndex else firstWord
        val lastWordIdx = TtsCore.findWordIndexByChar(wordMeta, chunk.endOffset - 1, -1)
        val lastWord = if (lastWordIdx >= chunkFirstWordIndex) lastWordIdx else chunkFirstWordIndex
        val firstWordIndex = if (session.currentWordIndex in chunkFirstWordIndex..lastWord) {
            session.currentWordIndex
        } else {
            chunkFirstWordIndex
        }
        var elapsed = 0
        if (firstWordIndex in wordMeta.indices) {
            highlightAtIndex(wordMeta[firstWordIndex].startOffset)
        }
        session.estimateTimerId = scheduler.setInterval(AppConstants.BOUNDARY_FALLBACK_MS) {
            if (generation != session.speechGeneration ||
                session.finishing ||
                session.state != AppConstants.STATE_PLAYING ||
                session.chunkIndex != startingChunkIndex
            ) {
                stopEstimateTimer()
                return@setInterval
            }
            elapsed += AppConstants.BOUNDARY_FALLBACK_MS
            val wordsPerMs = (AppConstants.WORDS_PER_MIN * rate) / 60_000.0
            val estimatedOffset = floor(elapsed * wordsPerMs).toInt()
            val idx = min(lastWord, firstWordIndex + estimatedOffset)
            if (idx >= firstWordIndex && idx != session.currentWordIndex && idx in wordMeta.indices) {
                highlightAtIndex(wordMeta[idx].startOffset)
            }
        }
    }

    private fun startKeepAliveTimer() {
        stopKeepAliveTimer()
        if (session.isMobile) return
        session.keepAliveTimerId = scheduler.setInterval(AppConstants.KEEP_ALIVE_MS) {
            if (session.finishing || session.state != AppConstants.STATE_PLAYING) return@setInterval
            try {
                if (speech.isSpeaking) {
                    speech.pause()
                    speech.resume()
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun speakChunk(chunk: TextChunk, generation: Int): Boolean {
        if (!session.supported) return false
        val rate = CoreUtils.clampNumber(dom.getVoiceRateValue(), 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
        val voice = getSelectedVoice()
        session.chunkHasBoundary = false
        val callbacks = object : SpeechUtteranceCallbacks {
            override fun onStart() {
                if (generation != session.speechGeneration || session.finishing) return
                if (!session.chunkHasBoundary) startEstimateTimer(chunk, generation)
            }

            override fun onBoundary(name: String?, charIndex: Int) {
                if (generation != session.speechGeneration || (!name.isNullOrEmpty() && name != "word")) return
                if (charIndex < 0) return
                session.chunkHasBoundary = true
                stopEstimateTimer()
                highlightAtIndex(chunk.startOffset + charIndex)
            }

            override fun onEnd() {
                if (generation != session.speechGeneration || session.finishing) return
                stopEstimateTimer()
                if (session.state == AppConstants.STATE_PLAYING) {
                    if (session.chunkIndex < chunks.lastIndex || appendNextLazyChunkToSpeech()) {
                        session.chunkIndex += 1
                        speakChunk(chunks[session.chunkIndex], generation)
                    } else {
                        stopTTS()
                    }
                } else if (session.state == AppConstants.STATE_PAUSED) {
                    session.visibilityInterrupted = true
                }
            }

            override fun onError(errorCode: String) {
                if (generation != session.speechGeneration || session.finishing) return
                if (errorCode == "interrupted" || errorCode == "canceled") {
                    stopEstimateTimer()
                    if (session.state == AppConstants.STATE_PLAYING) stopTTS()
                    else if (session.state == AppConstants.STATE_PAUSED) session.visibilityInterrupted = true
                    return
                }
                if (errorCode == "not-allowed" || session.state != AppConstants.STATE_IDLE) {
                    val message = if (errorCode == "not-allowed") {
                        "Speech permission was denied. Check your browser audio settings."
                    } else {
                        "Speech playback stopped unexpectedly. Try another voice or browser."
                    }
                    ui.showStatus(message, "error")
                    stopTTS()
                }
            }
        }
        return try {
            speech.speak(chunk.text, voice, rate, callbacks)
            true
        } catch (err: Throwable) {
            val msgStr = err.message.orEmpty()
            val isPermission = msgStr.contains("not-allowed", ignoreCase = true) ||
                msgStr.contains("NotAllowedError", ignoreCase = true) ||
                err.toString().contains("NotAllowedError", ignoreCase = true)
            val message = if (isPermission) {
                "Speech permission was denied. Check your browser audio settings."
            } else {
                "Speech playback stopped unexpectedly. Try another voice or browser."
            }
            ui.showStatus(message, "error")
            stopTTS()
            false
        }
    }

    fun restartFromWord(index: Int): Boolean {
        if (!session.supported || !hasSpokenContent()) return false
        clearPageHideTimer()
        val meta = wordMeta.getOrNull(index)
        val startChar = meta?.startOffset ?: 0
        if (dom.isLazyMode()) {
            val entries = dom.getLazyChunkEntries()
            val entryIdx = entries.indexOfFirst { startChar < it.endCharOffset }
            val startEntry = if (entryIdx >= 0) entries[entryIdx] else null
            val startText = startEntry?.text
            if (startEntry != null && startText != null) {
                val localStart = max(0, startChar - startEntry.startCharOffset)
                val slice = if (localStart < startText.length) startText.substring(localStart) else ""
                var trimStart = 0
                while (trimStart < slice.length && TtsCore.isWhitespaceAt(slice, trimStart)) trimStart += 1
                chunks = if (trimStart < slice.length) {
                    TtsCore.chunkText(
                        slice.substring(trimStart),
                        startEntry.startCharOffset + localStart + trimStart
                    ).toMutableList()
                } else {
                    ArrayList()
                }
                queuedChunkCount = entryIdx + 1
                if (chunks.isEmpty()) {
                    appendNextLazyChunkToSpeech()
                }
            } else {
                chunks = TtsCore.chunkText(session.fullSpokenText.substring(startChar), startChar).toMutableList()
                queuedChunkCount = entries.size
            }
        } else {
            chunks = TtsCore.chunkText(session.fullSpokenText.substring(startChar), startChar).toMutableList()
            queuedChunkCount = 0
        }
        session.chunkIndex = 0
        session.finishing = false
        session.visibilityInterrupted = false
        session.speechCanceledWhileHidden = false
        session.speechGeneration += 1
        try {
            speech.cancel()
        } catch (_: Throwable) {
        }
        setState(AppConstants.STATE_PLAYING)
        startKeepAliveTimer()
        if (chunks.isNotEmpty()) {
            if (speakChunk(chunks[0], session.speechGeneration)) {
                highlightAtIndex(startChar)
                return true
            }
            return false
        }
        stopTTS()
        return false
    }

    override fun startSpeech(startWordIndex: Int) {
        if (!session.supported) {
            ui.showStatus("Text-to-speech is not supported in your browser.", "error")
            return
        }
        if (!dom.hasReaderContent()) return
        if (wordMeta.isEmpty()) {
            clearHighlight()
            syncFromSnapshot(dom.prepareTokenization(startWordIndex, getFlushRender()))
            queuedChunkCount = 0
        } else if (dom.isLazyMode() && startWordIndex >= wordMeta.size) {
            syncFromSnapshot(dom.indexUpToWord(startWordIndex, getFlushRender()))
        }
        if (!hasSpokenContent()) {
            ui.showStatus("No text content available to read.", "info")
            return
        }
        val targetIndex = max(0, min(startWordIndex, wordMeta.lastIndex))
        if (restartFromWord(targetIndex)) {
            ui.announceLive("Text-to-speech started.")
        }
    }

    private fun pauseSynthForPause() {
        stopEstimateTimer()
        stopKeepAliveTimer()
        if (session.isMobile) {
            session.speechGeneration += 1
            try {
                speech.cancel()
            } catch (_: Throwable) {
            }
        } else {
            try {
                speech.pause()
            } catch (_: Throwable) {
            }
        }
        setState(AppConstants.STATE_PAUSED)
    }

    override fun pauseTTS() {
        if (session.state != AppConstants.STATE_PLAYING) return
        pauseSynthForPause()
        ui.announceLive("Text-to-speech paused.")
    }

    override fun resumeTTS() {
        if (session.state != AppConstants.STATE_PAUSED) return
        clearPageHideTimer()
        val isLongPause = session.pausedAt > 0L && (scheduler.nowMs() - session.pausedAt > AppConstants.KEEP_ALIVE_MS)
        if (session.isMobile ||
            session.speechCanceledWhileHidden ||
            session.visibilityInterrupted ||
            isLongPause ||
            !speech.isSpeaking
        ) {
            if (!restartFromWord(if (session.currentWordIndex >= 0) session.currentWordIndex else 0)) return
        } else {
            try {
                speech.resume()
            } catch (_: Throwable) {
            }
            setState(AppConstants.STATE_PLAYING)
            startKeepAliveTimer()
            if (!session.chunkHasBoundary && session.chunkIndex in chunks.indices) {
                startEstimateTimer(chunks[session.chunkIndex], session.speechGeneration)
            }
        }
        ui.announceLive("Text-to-speech resumed.")
    }

    override fun stopTTS(announce: Boolean) {
        if (session.finishing) return
        clearPageHideTimer()
        val wasActive = session.state != AppConstants.STATE_IDLE
        session.finishing = true
        session.speechGeneration += 1
        session.visibilityInterrupted = false
        session.speechCanceledWhileHidden = false
        stopEstimateTimer()
        stopKeepAliveTimer()
        if (session.supported) {
            try {
                speech.cancel()
            } catch (_: Throwable) {
            }
        }
        clearHighlight()
        if (wasActive) {
            setState(AppConstants.STATE_IDLE)
        }
        session.finishing = false
        if (wasActive && announce) {
            ui.announceLive("Text-to-speech stopped.")
        }
    }

    override fun togglePlayPause() {
        if (!session.supported) {
            ui.showStatus("Text-to-speech is not supported in your browser.", "error")
            return
        }
        when (session.state) {
            AppConstants.STATE_PLAYING -> pauseTTS()
            AppConstants.STATE_PAUSED -> resumeTTS()
            else -> startSpeech(0)
        }
    }

    override fun invalidateTokenization() {
        stopTTS()
        dom.clearTokenization()
        wordMeta = emptyList()
        chunks = ArrayList()
        queuedChunkCount = 0
        session.fullSpokenText = ""
        session.chunkIndex = 0
        session.currentWordIndex = -1
    }

    override fun onChunkRendered() = Unit

    override fun preTokenizeChunkElement(chunkElement: Any): Boolean {
        val didWrap = dom.preTokenizeChunkElement(chunkElement)
        if (!didWrap) return false
        val refreshed = dom.indexUpToWord(max(0, wordMeta.size - 1), null)
        syncFromSnapshot(refreshed)
        return true
    }

    override fun findOrTokenizeWordIndexAtPoint(chunkElement: Any?, clientX: Double, clientY: Double): Int? {
        if (wordMeta.isEmpty()) {
            clearHighlight()
            syncFromSnapshot(dom.prepareTokenization(0, getFlushRender()))
            queuedChunkCount = 0
        }
        if (chunkElement != null && dom.isLazyMode()) {
            if (dom.preTokenizeChunkElement(chunkElement)) {
                syncFromSnapshot(dom.indexUpToWord(max(0, wordMeta.size - 1), null))
            }
        }
        val idx = dom.findWordIndexAtPoint(chunkElement, clientX, clientY)
        return if (idx != null && idx in wordMeta.indices) idx else null
    }

    override fun setVoiceRate(rate: Double) {
        val clamped = CoreUtils.clampNumber(rate, 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
        dom.setVoiceRateUi(clamped, TtsCore.formatRateLabel(clamped))
    }

    fun onVoiceRateCommitted(rate: Double) {
        val clamped = CoreUtils.clampNumber(rate, 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
        val label = TtsCore.formatRateLabel(clamped)
        dom.setVoiceRateUi(clamped, label)
        ui.announceLive("Speech speed changed to $label.")
        if (session.state == AppConstants.STATE_PLAYING) {
            restartFromWord(if (session.currentWordIndex >= 0) session.currentWordIndex else 0)
        } else if (session.state == AppConstants.STATE_PAUSED) {
            session.visibilityInterrupted = true
        }
    }

    override fun cycleVoiceSpeed(): Double {
        val current = CoreUtils.clampNumber(dom.getVoiceRateValue(), 0.5, 2.5, AppConstants.DEFAULT_VOICE_RATE)
        val next = TtsCore.nextSpeedStep(current)
        onVoiceRateCommitted(next)
        return next
    }

    override fun selectVoice() {
        if (session.state == AppConstants.STATE_PLAYING) {
            restartFromWord(if (session.currentWordIndex >= 0) session.currentWordIndex else 0)
        } else if (session.state == AppConstants.STATE_PAUSED) {
            session.visibilityInterrupted = true
        }
    }

    private fun pauseForBackground() {
        if (session.state != AppConstants.STATE_PLAYING) return
        session.visibilityInterrupted = true
        pauseSynthForPause()
    }

    override fun onVisibilityChange(hidden: Boolean) {
        if (hidden) pauseForBackground()
    }

    override fun onPageHide() {
        clearPageHideTimer()
        pauseForBackground()
        if (session.state == AppConstants.STATE_PAUSED) {
            session.pageHideTimerId = scheduler.setTimeout(AppConstants.PAGEHIDE_CANCEL_TIMEOUT) {
                session.pageHideTimerId = null
                if (session.state != AppConstants.STATE_PAUSED) return@setTimeout
                session.speechCanceledWhileHidden = true
                session.speechGeneration += 1
                try {
                    speech.cancel()
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun onPageShow() {
        clearPageHideTimer()
    }
}
