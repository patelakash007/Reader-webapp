package io.reader.tts

import io.reader.core.AppConstants
import io.reader.core.TtsSessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class TtsCoreAndControllerTest {

    @Test
    fun chunkTextRespectsBoundariesAndUtf16SurrogatePairs() {
        val sentenceText = "A".repeat(100) + ". " + "B".repeat(120)
        val chunks = TtsCore.chunkText(sentenceText)
        assertEquals(2, chunks.size)
        assertEquals("A".repeat(100) + ".", chunks[0].text)
        assertEquals(0, chunks[0].startOffset)
        assertEquals("B".repeat(120), chunks[1].text)
        assertEquals(102, chunks[1].startOffset)

        // Surrogate pair (😀 = \uD83D\uDE00) straddling chunk boundary must never be split
        val emoji = "\uD83D\uDE00"
        val emojiStr = "x".repeat(189) + emoji + "y".repeat(20)
        val emojiChunks = TtsCore.chunkText(emojiStr, targetLen = 190)
        assertTrue(emojiChunks.size >= 2)
        for (c in emojiChunks) {
            val last = c.text.last()
            val first = c.text.first()
            assertFalse(last.isHighSurrogate(), "Chunk ended with dangling high surrogate")
            assertFalse(first.isLowSurrogate(), "Chunk started with dangling low surrogate")
        }
    }

    @Test
    fun voiceDeduplicationSortingResolutionAndSpeedSteps() {
        val list = listOf(
            VoiceInfo("Zed", "fr-FR", "fr-1", false),
            VoiceInfo("Default EN", "en-US", "en-1", true),
            VoiceInfo("Default EN", "en-US", "en-dup", false),
            VoiceInfo("Alpha UK", "en-GB", "gb-1", false)
        )
        val sorted = TtsCore.deduplicateAndSortVoices(list)
        assertEquals(3, sorted.size)
        assertEquals("en-1", sorted[0].voiceURI)
        assertEquals("gb-1", sorted[1].voiceURI)
        assertEquals("fr-1", sorted[2].voiceURI)

        assertEquals(1, TtsCore.resolveVoiceIndex(sorted, "gb-1", "fr-FR"))
        assertEquals(2, TtsCore.resolveVoiceIndex(sorted, "", "fr-FR"))
        assertEquals(0, TtsCore.resolveVoiceIndex(sorted, "", "en-AU"))

        assertEquals(1.0, TtsCore.nextSpeedStep(0.8))
        assertEquals(1.2, TtsCore.nextSpeedStep(1.0))
        assertEquals(0.8, TtsCore.nextSpeedStep(2.0))
        assertEquals("1.5x", TtsCore.formatRateLabel(1.5))
    }

    @Test
    fun highlightLookup150kWordsBenchmark() {
        val words = ArrayList<WordSpanRange>(150_000)
        var off = 0
        for (i in 0 until 150_000) {
            words.add(WordSpanRange(off, off + 5, i))
            off += 6
        }
        val mark = TimeSource.Monotonic.markNow()
        var hint = -1
        for (k in 0 until 10_000) {
            val idx = (k * 13) % 150_000
            val found = TtsCore.findWordIndexByChar(words, idx * 6 + 2, hint)
            assertEquals(idx, found)
            hint = found
        }
        val elapsedMs = mark.elapsedNow().inWholeMilliseconds
        assertTrue(elapsedMs < 1_000, "10k lookups over 150k words took ${elapsedMs}ms")
    }

    private class FakeUi : TtsUiCallbacks {
        val statuses = ArrayList<Pair<String, String>>()
        val announcements = ArrayList<String>()
        var audioBarFocusable = false
        override fun showStatus(message: String, type: String) { statuses.add(message to type) }
        override fun announceLive(message: String) { announcements.add(message) }
        override fun setContainerFocusable(containerId: String, focusable: Boolean) {
            if (containerId == "audioPlayerBar") audioBarFocusable = focusable
        }
        override fun isListenSectionOpen(): Boolean = false
    }

    private class FakeScheduler : TtsSchedulerBridge {
        var now = 1_000L
        private var nextId = 1
        val intervals = LinkedHashMap<Int, Pair<Int, () -> Unit>>()
        val timeouts = LinkedHashMap<Int, Pair<Int, () -> Unit>>()
        override fun nowMs(): Long = now
        override fun setInterval(delayMs: Int, block: () -> Unit): Int = nextId++.also { intervals[it] = delayMs to block }
        override fun clearInterval(id: Int) { intervals.remove(id) }
        override fun setTimeout(delayMs: Int, block: () -> Unit): Int = nextId++.also { timeouts[it] = delayMs to block }
        override fun clearTimeout(id: Int) { timeouts.remove(id) }
    }

    private class FakeSpeech(override val isSupported: Boolean = true) : SpeechEngineBridge {
        override var isSpeaking: Boolean = false
        var voiceList: List<VoiceInfo> = listOf(VoiceInfo("US", "en-US", "us-1", true))
        var throwOnSpeak: Throwable? = null
        val spoken = ArrayList<String>()
        var lastCallbacks: SpeechUtteranceCallbacks? = null
        var cancelCalls = 0
        var pauseCalls = 0
        var resumeCalls = 0

        override fun getVoices(): List<VoiceInfo> = voiceList
        override fun setOnVoicesChanged(callback: () -> Unit) = Unit
        override fun speak(text: String, voice: VoiceInfo?, rate: Double, callbacks: SpeechUtteranceCallbacks) {
            throwOnSpeak?.let { throw it }
            isSpeaking = true
            spoken.add(text)
            lastCallbacks = callbacks
        }
        override fun pause() { pauseCalls += 1 }
        override fun resume() { resumeCalls += 1 }
        override fun cancel() { cancelCalls += 1; isSpeaking = false }
    }

    private class FakeDom(private val text: String) : TtsDomBridge {
        val words = ArrayList<WordSpanRange>()
        var lastHighlighted = -1
        var lastUiState = AppConstants.STATE_IDLE
        var rateValue = "1.0"
        var lazyChunks = ArrayList<LazyIndexedChunk>()
        var lazyMode = false
        var allLazyTexts = listOf<String>()
        private var lazyIdx = 0
        private var builtText = ""

        init {
            var pos = 0
            for (w in text.split(" ")) {
                if (w.isEmpty()) continue
                val start = text.indexOf(w, pos)
                words.add(WordSpanRange(start, start + w.length, words.size))
                pos = start + w.length
            }
        }

        override fun hasReaderContent(): Boolean = true
        override fun prepareTokenization(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot {
            if (lazyMode) {
                lazyChunks.clear()
                lazyIdx = 0
                builtText = ""
                indexNextLazyChunk()
                return TokenizationSnapshot(words, builtText)
            }
            return TokenizationSnapshot(words, text)
        }
        override fun isLazyMode(): Boolean = lazyMode
        override fun getLazyChunkEntries(): List<LazyIndexedChunk> = lazyChunks
        override fun hasMoreLazyChunks(): Boolean = lazyIdx < allLazyTexts.size
        override fun indexNextLazyChunk(): LazyIndexedChunk? {
            if (lazyIdx >= allLazyTexts.size) return null
            val part = allLazyTexts[lazyIdx++]
            val start = builtText.length
            builtText += part
            val entry = LazyIndexedChunk(start, builtText.length)
            lazyChunks.add(entry)
            return entry
        }
        var indexUpToWordCalls = 0
        override fun indexUpToWord(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot {
            indexUpToWordCalls += 1
            return TokenizationSnapshot(words, if (lazyMode) builtText else text)
        }
        override fun preTokenizeChunkElement(chunkElement: Any): Boolean {
            // Simulates hovering ahead on chunk 1 while playing chunk 0
            if (lazyMode && hasMoreLazyChunks() && chunkElement != "already-tokenized") {
                indexNextLazyChunk()
                return true
            }
            return false
        }
        override fun findWordIndexAtPoint(chunkElement: Any?, clientX: Double, clientY: Double): Int? = 0
        override fun highlightWord(wordIndex: Int, prevWordIndex: Int) { lastHighlighted = wordIndex }
        override fun clearHighlight(prevWordIndex: Int) { lastHighlighted = -1 }
        override fun clearTokenization() = Unit
        override fun updatePlaybackUi(state: String, isListenOpen: Boolean) { lastUiState = state }
        override fun updateVoicesUi(voices: List<VoiceInfo>, selectedValue: String) = Unit
        override fun getSelectedVoiceValue(): String = "us-1"
        override fun getVoiceRateValue(): String = rateValue
        override fun setVoiceRateUi(rate: Double, label: String) { rateValue = rate.toString() }
        override fun getUserLanguage(): String = "en-US"
    }

    @Test
    fun controllerLifecycleSyncErrorAndHoverAheadPreservation() {
        val ui = FakeUi()
        val sched = FakeScheduler()
        val speech = FakeSpeech()
        val dom = FakeDom("Hello world from Kotlin").apply {
            lazyMode = true
            allLazyTexts = listOf("Hello world ", "from ", "Kotlin")
        }
        val ctrl = TtsController(TtsSessionState(), ui, dom, speech, sched) { null }

        ctrl.startSpeech(0)
        assertEquals(AppConstants.STATE_PLAYING, ctrl.state)
        assertTrue(ui.audioBarFocusable)
        assertEquals(listOf("Hello world "), speech.spoken)

        // Hovering an already-tokenized chunk must NOT trigger O(N) indexUpToWord snapshot copies
        val callsBeforeNoopHover = dom.indexUpToWordCalls
        assertFalse(ctrl.preTokenizeChunkElement("already-tokenized"))
        assertEquals(callsBeforeNoopHover, dom.indexUpToWordCalls)

        // Hover ahead indexes chunk 1 BEFORE chunk 0 ends — must NOT skip chunk 1!
        assertTrue(ctrl.preTokenizeChunkElement("chunk-1"))
        assertEquals(callsBeforeNoopHover + 1, dom.indexUpToWordCalls)
        speech.lastCallbacks!!.onEnd()
        assertEquals(listOf("Hello world ", "from "), speech.spoken)

        // Next chunk chains cleanly
        speech.lastCallbacks!!.onEnd()
        assertEquals(listOf("Hello world ", "from ", "Kotlin"), speech.spoken)

        // Finish returns cleanly to idle
        speech.lastCallbacks!!.onEnd()
        assertEquals(AppConstants.STATE_IDLE, ctrl.state)
        assertFalse(ui.audioBarFocusable)

        // Synchronous NotAllowedError from speak() must reset to idle & show permission banner
        speech.throwOnSpeak = RuntimeException("NotAllowedError: blocked")
        ctrl.startSpeech(0)
        assertEquals(AppConstants.STATE_IDLE, ctrl.state)
        assertTrue(ui.statuses.any { it.second == "error" && it.first.contains("permission", ignoreCase = true) })
    }

    @Test
    fun pageHideCancelAndDesktopLongPauseRestart() {
        val ui = FakeUi()
        val sched = FakeScheduler()
        val speech = FakeSpeech()
        val dom = FakeDom("One two three four")
        val session = TtsSessionState(isMobile = false)
        val ctrl = TtsController(session, ui, dom, speech, sched) { null }

        ctrl.startSpeech(0)
        assertEquals(AppConstants.STATE_PLAYING, ctrl.state)
        ctrl.pauseTTS()
        assertEquals(AppConstants.STATE_PAUSED, ctrl.state)

        // Short pause (<10s) resumes via synth.resume()
        sched.now += 2_000
        ctrl.resumeTTS()
        assertEquals(1, speech.resumeCalls)

        // Long pause (>10s) restarts cleanly from currentWordIndex
        ctrl.pauseTTS()
        sched.now += 15_000
        val beforeSpeak = speech.spoken.size
        ctrl.resumeTTS()
        assertEquals(beforeSpeak + 1, speech.spoken.size)

        // pagehide pauses and schedules 15s cancel timeout
        ctrl.onPageHide()
        assertEquals(AppConstants.STATE_PAUSED, ctrl.state)
        assertEquals(1, sched.timeouts.size)
        val timeoutFn = sched.timeouts.values.first().second
        timeoutFn()
        assertTrue(session.speechCanceledWhileHidden)
    }
}
