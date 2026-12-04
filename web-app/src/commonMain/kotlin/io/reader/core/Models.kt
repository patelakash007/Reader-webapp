package io.reader.core

/**
 * Visual reading preset pairing a system font stack key with a CSS theme key.
 */
data class Preset(
    val name: String,
    val font: String,
    val theme: String,
    val desc: String
)

/**
 * Platform-independent UI, preset carousel, and touch-gesture state.
 */
data class ReaderUiState(
    var currentText: String = "",
    var currentPresetIndex: Int = 0,
    var currentMode: String = AppConstants.MODE_LIGHT,
    var toolbarTimerId: Int? = null,
    var gestureHintTimerId: Int? = null,
    var statusTimerId: Int? = null,
    var dragStartX: Double = 0.0,
    var dragCurrentX: Double = 0.0,
    var dragStartIndex: Int = 0,
    var isDraggingCarousel: Boolean = false,
    var carouselWidth: Double = 0.0,
    var gestureStartX: Double = 0.0,
    var gestureStartY: Double = 0.0,
    var gestureStartTime: Long = 0L,
    var isGesture: Boolean = false,
    var lastCarouselDragDistance: Double = 0.0
)

/**
 * Pure reader render lifecycle state (DOM focus restoration target `lastActiveElement`
 * lives in the `jsMain` navigation adapter).
 */
class ReaderRuntimeState(
    var activeRenderId: Int = 0,
    var flushRender: (() -> Unit)? = null
) {
    /**
     * Cancels any in-flight incremental render by bumping [activeRenderId] and clearing [flushRender].
     */
    fun cancelPendingRender(): Int {
        activeRenderId += 1
        flushRender = null
        return activeRenderId
    }
}

/**
 * Platform-independent TTS playback session state.
 */
data class TtsSessionState(
    var voicesSignature: String = "",
    var fullSpokenText: String = "",
    var chunkIndex: Int = 0,
    var currentWordIndex: Int = -1,
    var state: String = AppConstants.STATE_IDLE,
    var finishing: Boolean = false,
    var chunkHasBoundary: Boolean = false,
    var estimateTimerId: Int? = null,
    var keepAliveTimerId: Int? = null,
    var pageHideTimerId: Int? = null,
    var speechGeneration: Int = 0,
    var visibilityInterrupted: Boolean = false,
    var speechCanceledWhileHidden: Boolean = false,
    var pausedAt: Long = 0L,
    var isSpeaking: Boolean = false,
    var supported: Boolean = false,
    var isMobile: Boolean = false
)

/**
 * Pure root state container bundling UI, reader-runtime, and TTS session state.
 * 100% KMP `commonMain`-safe; `jsMain` wraps this with DOM elements and browser APIs.
 */
class AppState(
    val ui: ReaderUiState = ReaderUiState(),
    val reader: ReaderRuntimeState = ReaderRuntimeState(),
    val tts: TtsSessionState = TtsSessionState()
)
