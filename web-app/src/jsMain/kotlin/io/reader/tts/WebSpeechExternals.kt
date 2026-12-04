package io.reader.tts

external interface JsSpeechSynthesisVoice {
    val name: String
    val lang: String
    val voiceURI: String
    val default: Boolean
}

external interface JsSpeechSynthesisEvent {
    val name: String?
    val charIndex: Int
}

external interface JsSpeechSynthesisErrorEvent {
    val error: String?
}

external interface JsSpeechSynthesisUtterance {
    var voice: JsSpeechSynthesisVoice?
    var lang: String
    var rate: Double
    var pitch: Double
    var onstart: (() -> Unit)?
    var onend: (() -> Unit)?
    var onboundary: ((JsSpeechSynthesisEvent) -> Unit)?
    var onerror: ((JsSpeechSynthesisErrorEvent) -> Unit)?
}

external interface JsSpeechSynthesis {
    val speaking: Boolean
    val paused: Boolean
    val pending: Boolean
    var onvoiceschanged: (() -> Unit)?
    fun getVoices(): Array<JsSpeechSynthesisVoice>
    fun speak(utterance: JsSpeechSynthesisUtterance)
    fun pause()
    fun resume()
    fun cancel()
}

internal object WebSpeechSupport {
    fun isSupported(): Boolean {
        return js(
            "typeof window !== 'undefined' && 'speechSynthesis' in window && window.speechSynthesis != null && 'SpeechSynthesisUtterance' in window && typeof window.SpeechSynthesisUtterance === 'function'"
        ) as Boolean
    }

    fun getSynth(): JsSpeechSynthesis? {
        if (!isSupported()) return null
        return js("window.speechSynthesis").unsafeCast<JsSpeechSynthesis>()
    }

    fun createUtterance(text: String): JsSpeechSynthesisUtterance {
        return js("new window.SpeechSynthesisUtterance(text)").unsafeCast<JsSpeechSynthesisUtterance>()
    }
}
