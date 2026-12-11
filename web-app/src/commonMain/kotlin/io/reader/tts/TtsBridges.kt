package io.reader.tts

interface TtsUiCallbacks {
    fun showStatus(message: String, type: String = "info")
    fun announceLive(message: String)
    fun setContainerFocusable(containerId: String, focusable: Boolean)
    fun isListenSectionOpen(): Boolean
}

interface TtsControllerApi {
    val isSupported: Boolean
    val isSpeaking: Boolean
    val state: String
    fun startSpeech(startWordIndex: Int = 0)
    fun togglePlayPause()
    fun pauseTTS()
    fun resumeTTS()
    fun stopTTS(announce: Boolean = true)
    fun invalidateTokenization()
    fun onChunkRendered()
    fun preTokenizeChunkElement(chunkElement: Any): Boolean
    fun findOrTokenizeWordIndexAtPoint(chunkElement: Any?, clientX: Double, clientY: Double): Int?
    fun setVoiceRate(rate: Double)
    fun cycleVoiceSpeed(): Double
    fun selectVoice()
    fun initVoices()
    fun onVisibilityChange(hidden: Boolean)
    fun onPageHide()
    fun onPageShow()
}

data class LazyIndexedChunk(
    val startCharOffset: Int,
    val endCharOffset: Int,
    val text: String? = null
)

interface TtsDomBridge {
    fun hasReaderContent(): Boolean
    fun prepareTokenization(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot
    fun isLazyMode(): Boolean
    fun getLazyChunkEntries(): List<LazyIndexedChunk>
    fun hasMoreLazyChunks(): Boolean
    fun indexNextLazyChunk(): LazyIndexedChunk?
    fun indexUpToWord(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot
    fun preTokenizeChunkElement(chunkElement: Any): Boolean
    fun findWordIndexAtPoint(chunkElement: Any?, clientX: Double, clientY: Double): Int?
    fun highlightWord(wordIndex: Int, prevWordIndex: Int)
    fun clearHighlight(prevWordIndex: Int)
    fun clearTokenization()
    fun updatePlaybackUi(state: String, isListenOpen: Boolean)
    fun updateVoicesUi(voices: List<VoiceInfo>, selectedValue: String)
    fun getSelectedVoiceValue(): String
    fun getVoiceRateValue(): String
    fun setVoiceRateUi(rate: Double, label: String)
    fun getUserLanguage(): String
}

data class TokenizationSnapshot(
    val words: List<WordSpanRange>,
    val fullText: String
)

interface SpeechUtteranceCallbacks {
    fun onStart()
    fun onBoundary(name: String?, charIndex: Int)
    fun onEnd()
    fun onError(errorCode: String)
}

interface SpeechEngineBridge {
    val isSupported: Boolean
    val isSpeaking: Boolean
    fun getVoices(): List<VoiceInfo>
    fun setOnVoicesChanged(callback: () -> Unit)
    fun speak(
        text: String,
        voice: VoiceInfo?,
        rate: Double,
        callbacks: SpeechUtteranceCallbacks
    )
    fun pause()
    fun resume()
    fun cancel()
}

interface TtsSchedulerBridge {
    fun nowMs(): Long
    fun setInterval(delayMs: Int, block: () -> Unit): Int
    fun clearInterval(id: Int)
    fun setTimeout(delayMs: Int, block: () -> Unit): Int
    fun clearTimeout(id: Int)
}
