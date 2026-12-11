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
        val spokenRates = ArrayList<Double>()
        val spokenVoices = ArrayList<VoiceInfo?>()
        var lastCallbacks: SpeechUtteranceCallbacks? = null
        var onVoicesChangedCallback: (() -> Unit)? = null
        var cancelCalls = 0
        var pauseCalls = 0
        var resumeCalls = 0

        override fun getVoices(): List<VoiceInfo> = voiceList
        override fun setOnVoicesChanged(callback: () -> Unit) {
            onVoicesChangedCallback = callback
        }
        override fun speak(text: String, voice: VoiceInfo?, rate: Double, callbacks: SpeechUtteranceCallbacks) {
            throwOnSpeak?.let { throw it }
            isSpeaking = true
            spoken.add(text)
            spokenRates.add(rate)
            spokenVoices.add(voice)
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
        var voiceSelection = "us-1"
        var hasContent = true
        var voiceUiUpdates = 0
        var lastUpdatedVoices: List<VoiceInfo> = emptyList()
        var lastSelectedVoiceUi = ""
        var clearTokenizationCalls = 0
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

        override fun hasReaderContent(): Boolean = hasContent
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
        override fun clearTokenization() { clearTokenizationCalls += 1 }
        override fun updatePlaybackUi(state: String, isListenOpen: Boolean) { lastUiState = state }
        override fun updateVoicesUi(voices: List<VoiceInfo>, selectedValue: String) {
            voiceUiUpdates += 1
            lastUpdatedVoices = voices
            lastSelectedVoiceUi = selectedValue
            if (selectedValue.isNotEmpty()) voiceSelection = selectedValue
        }
        override fun getSelectedVoiceValue(): String = voiceSelection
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

    @Test
    fun chunkTextClauseWhitespaceHardSplitAndOffsets() {
        assertEquals(emptyList(), TtsCore.chunkText(""))

        // Short text stays in single chunk with baseOffset applied
        val shortChunks = TtsCore.chunkText("Short sentence.", baseOffset = 50, targetLen = 190)
        assertEquals(1, shortChunks.size)
        assertEquals(TextChunk("Short sentence.", 50, 65), shortChunks[0])

        // Clause boundary split (comma >= start + 80, no sentence terminator)
        val clauseText = "a".repeat(95) + ", " + "b".repeat(120)
        val clauseChunks = TtsCore.chunkText(clauseText, baseOffset = 10, targetLen = 190)
        assertEquals(2, clauseChunks.size)
        assertEquals("a".repeat(95) + ",", clauseChunks[0].text)
        assertEquals(10, clauseChunks[0].startOffset)
        assertEquals(10 + 96, clauseChunks[0].endOffset)
        assertEquals("b".repeat(120), clauseChunks[1].text)
        assertEquals(10 + 97, clauseChunks[1].startOffset)

        // Whitespace fallback when no sentence or clause boundary exists
        val wsText = "word ".repeat(50).trim()
        val wsChunks = TtsCore.chunkText(wsText, targetLen = 100)
        assertTrue(wsChunks.size >= 3)
        for (c in wsChunks) {
            assertTrue(c.text.length <= 100, "Chunk exceeded targetLen: ${c.text.length}")
            assertFalse(c.text.startsWith(" "), "Chunk should not start with leading space")
        }

        // Hard split on unbroken token longer than targetLen
        val unbroken = "x".repeat(250)
        val hardChunks = TtsCore.chunkText(unbroken, targetLen = 100)
        assertEquals(listOf(100, 100, 50), hardChunks.map { it.text.length })
        assertEquals(unbroken, hardChunks.joinToString("") { it.text })
    }

    @Test
    fun wordIndexLookupAndVoiceResolutionEdgeCases() {
        assertEquals(-1, TtsCore.findWordIndexByChar(emptyList(), 0))
        assertEquals(-1, TtsCore.findFirstWordEndingAfter(emptyList(), 0))

        val words = listOf(
            WordSpanRange(2, 5, 0),   // [2, 5)
            WordSpanRange(7, 11, 1),  // [7, 11)
            WordSpanRange(15, 19, 2)  // [15, 19)
        )
        // Before first word
        assertEquals(-1, TtsCore.findWordIndexByChar(words, 0))
        assertEquals(-1, TtsCore.findWordIndexByChar(words, 1))
        // Gap between words resolves to preceding word
        assertEquals(0, TtsCore.findWordIndexByChar(words, 6))
        // Hint fast path (same word & next word) and backward jump miss
        assertEquals(1, TtsCore.findWordIndexByChar(words, 8, hintIndex = 1))
        assertEquals(2, TtsCore.findWordIndexByChar(words, 16, hintIndex = 1))
        assertEquals(0, TtsCore.findWordIndexByChar(words, 3, hintIndex = 2))
        // Past last word returns last word
        assertEquals(2, TtsCore.findWordIndexByChar(words, 50))

        // findFirstWordEndingAfter boundaries
        assertEquals(0, TtsCore.findFirstWordEndingAfter(words, 0))
        assertEquals(0, TtsCore.findFirstWordEndingAfter(words, 4))
        assertEquals(1, TtsCore.findFirstWordEndingAfter(words, 5))
        assertEquals(2, TtsCore.findFirstWordEndingAfter(words, 11))
        assertEquals(-1, TtsCore.findFirstWordEndingAfter(words, 19))

        // resolveVoiceIndex fallbacks
        assertEquals(-1, TtsCore.resolveVoiceIndex(emptyList(), "any", "en-US"))
        val voices = listOf(
            VoiceInfo("DE", "de-DE", "de-1", false),
            VoiceInfo("JP", "ja-JP", "ja-1", true),
            VoiceInfo("FR", "fr-FR", "fr-1", false)
        )
        assertEquals(2, TtsCore.resolveVoiceIndex(voices, "2", "en-US"))
        assertEquals(0, TtsCore.resolveVoiceIndex(voices, "", "de-AT")) // language family match
        assertEquals(1, TtsCore.resolveVoiceIndex(voices, "", "es-ES")) // isDefault fallback
        val noDefaults = voices.map { it.copy(isDefault = false) }
        assertEquals(0, TtsCore.resolveVoiceIndex(noDefaults, "", "es-ES")) // index 0 fallback

        // Intermediate speed steps and formatting
        assertEquals(1.2, TtsCore.nextSpeedStep(1.1))
        assertEquals(1.5, TtsCore.nextSpeedStep(1.45))
        assertEquals(0.8, TtsCore.nextSpeedStep(2.5))
        assertEquals("1.0x", TtsCore.formatRateLabel(1.0))
        assertEquals("2.0x", TtsCore.formatRateLabel(1.99))
    }

    @Test
    fun voicePollingDeduplicationAndTimeoutStop() {
        val ui = FakeUi()
        val sched = FakeScheduler()
        val speech = FakeSpeech().apply { voiceList = emptyList() }
        val dom = FakeDom("Hello world")
        val ctrl = TtsController(TtsSessionState(), ui, dom, speech, sched) { null }

        ctrl.initVoices()
        assertEquals(1, sched.intervals.size, "Should schedule voice polling interval when voices initially empty")
        assertEquals(0, dom.voiceUiUpdates)

        // Voices arrive asynchronously during polling
        speech.voiceList = listOf(
            VoiceInfo("Beta", "fr-FR", "fr-1", false),
            VoiceInfo("Alpha", "en-US", "us-1", true)
        )
        val pollTick = sched.intervals.values.first().second
        pollTick()
        assertEquals(1, dom.voiceUiUpdates)
        assertEquals(0, sched.intervals.size, "Polling should stop once voices arrive")

        // Calling populateVoices again with identical voices must not re-render UI
        ctrl.populateVoices()
        assertEquals(1, dom.voiceUiUpdates)

        // Timeout test: when voices never arrive, polling stops after VOICE_POLL_TIMEOUT
        val sched2 = FakeScheduler()
        val speech2 = FakeSpeech().apply { voiceList = emptyList() }
        val ctrl2 = TtsController(TtsSessionState(), FakeUi(), FakeDom("Hello"), speech2, sched2) { null }
        ctrl2.initVoices()
        assertEquals(1, sched2.intervals.size)
        val poll2 = sched2.intervals.values.first().second
        repeat(AppConstants.VOICE_POLL_TIMEOUT / AppConstants.VOICE_POLL_MS) {
            if (sched2.intervals.isNotEmpty()) poll2()
        }
        assertEquals(0, sched2.intervals.size, "Voice polling must stop after timeout")
    }

    @Test
    fun boundaryCancelsEstimateTimerAndStaleCallbacksAreIgnored() {
        val ui = FakeUi()
        val sched = FakeScheduler()
        val speech = FakeSpeech()
        val dom = FakeDom("One two three four five six")
        val session = TtsSessionState(isMobile = true) // disable keepAlive to isolate estimateTimer
        val ctrl = TtsController(session, ui, dom, speech, sched) { null }

        ctrl.startSpeech(0)
        val firstCallbacks = speech.lastCallbacks!!
        firstCallbacks.onStart()
        assertEquals(1, sched.intervals.size, "Estimate timer should start on onStart when no boundary yet")
        assertEquals(0, dom.lastHighlighted)

        // Advance estimate timer enough ticks to estimate word movement (180 wpm at 1.0x = 3 words/sec -> 400ms >= 1 word)
        val estimateTick = sched.intervals.values.first().second
        repeat(4) { estimateTick() }
        assertTrue(dom.lastHighlighted >= 1, "Estimate timer should advance highlight, got ${dom.lastHighlighted}")

        // Non-word boundary and negative charIndex must be ignored
        firstCallbacks.onBoundary("sentence", 14)
        firstCallbacks.onBoundary("word", -5)
        assertFalse(session.chunkHasBoundary)
        assertEquals(1, sched.intervals.size)

        // Real word boundary stops estimate timer and highlights exact word
        firstCallbacks.onBoundary("word", 14) // "four" starts at index 14
        assertTrue(session.chunkHasBoundary)
        assertEquals(0, sched.intervals.size, "Word boundary must cancel estimate timer")
        assertEquals(3, dom.lastHighlighted)

        // Restarting bumps speechGeneration; stale callbacks from first utterance must be ignored
        ctrl.startSpeech(0)
        assertEquals(AppConstants.STATE_PLAYING, ctrl.state)
        firstCallbacks.onEnd()
        firstCallbacks.onError("synthesis-failed")
        assertEquals(AppConstants.STATE_PLAYING, ctrl.state, "Stale callbacks must not affect new generation")
        assertTrue(ui.statuses.isEmpty(), "Stale error callback must not display status banner")
    }

    @Test
    fun asyncErrorsMobilePauseVisibilityKeepAliveAndSpeedVoiceChanges() {
        val ui = FakeUi()
        val sched = FakeScheduler()
        val speech = FakeSpeech().apply {
            voiceList = listOf(
                VoiceInfo("US", "en-US", "us-1", true),
                VoiceInfo("UK", "en-GB", "gb-1", false)
            )
        }
        val dom = FakeDom("Alpha beta gamma delta")
        val session = TtsSessionState(isMobile = false)
        val ctrl = TtsController(session, ui, dom, speech, sched) { null }
        ctrl.initVoices()

        // togglePlayPause cycles idle -> playing -> paused -> playing
        ctrl.togglePlayPause()
        assertEquals(AppConstants.STATE_PLAYING, ctrl.state)
        assertEquals(1, sched.intervals.size, "Desktop playback should start keep-alive interval")

        // Keep-alive interval pauses and resumes synth while speaking
        val keepAlive = sched.intervals.values.first().second
        keepAlive()
        assertEquals(1, speech.pauseCalls)
        assertEquals(1, speech.resumeCalls)

        // Speed change while playing restarts speech with new rate
        val nextRate = ctrl.cycleVoiceSpeed()
        assertEquals(1.2, nextRate)
        assertEquals(1.2, speech.spokenRates.last())
        assertEquals(AppConstants.STATE_PLAYING, ctrl.state)

        // Voice change while playing restarts with newly selected voice
        dom.voiceSelection = "gb-1"
        ctrl.selectVoice()
        assertEquals("gb-1", speech.spokenVoices.last()?.voiceURI)

        // Visibility hidden while playing pauses and marks visibilityInterrupted -> resume restarts instead of synth.resume()
        val speaksBeforeHide = speech.spoken.size
        val resumesBeforeHide = speech.resumeCalls
        ctrl.onVisibilityChange(hidden = true)
        assertEquals(AppConstants.STATE_PAUSED, ctrl.state)
        assertTrue(session.visibilityInterrupted)
        ctrl.resumeTTS()
        assertEquals(speaksBeforeHide + 1, speech.spoken.size)
        assertEquals(resumesBeforeHide, speech.resumeCalls)

        // pagehide schedules cancel timeout; pageshow cancels it before it fires
        ctrl.onPageHide()
        assertEquals(1, sched.timeouts.size)
        ctrl.onPageShow()
        assertEquals(0, sched.timeouts.size)

        // Async error codes: interrupted while playing stops without error banner
        ctrl.resumeTTS()
        speech.lastCallbacks!!.onError("interrupted")
        assertEquals(AppConstants.STATE_IDLE, ctrl.state)
        assertTrue(ui.statuses.isEmpty())

        // synthesis-failed shows unexpected stop error banner
        ctrl.startSpeech(0)
        speech.lastCallbacks!!.onError("synthesis-failed")
        assertEquals(AppConstants.STATE_IDLE, ctrl.state)
        assertTrue(ui.statuses.any { it.second == "error" && it.first.contains("unexpectedly", ignoreCase = true) })

        // Mobile pause cancels synth instead of pausing and does not start keep-alive timer
        val mSched = FakeScheduler()
        val mSpeech = FakeSpeech()
        val mSession = TtsSessionState(isMobile = true)
        val mCtrl = TtsController(mSession, FakeUi(), FakeDom("Mobile test words"), mSpeech, mSched) { null }
        mCtrl.startSpeech(0)
        assertEquals(0, mSched.intervals.size, "Mobile should not schedule keep-alive interval")
        val cancelsBefore = mSpeech.cancelCalls
        mCtrl.pauseTTS()
        assertEquals(AppConstants.STATE_PAUSED, mCtrl.state)
        assertEquals(0, mSpeech.pauseCalls)
        assertEquals(cancelsBefore + 1, mSpeech.cancelCalls)

        // Resume on mobile restarts from word
        val speaksBeforeResume = mSpeech.spoken.size
        mCtrl.resumeTTS()
        assertEquals(speaksBeforeResume + 1, mSpeech.spoken.size)

        // invalidateTokenization stops playback and resets tokenization
        mCtrl.invalidateTokenization()
        assertEquals(AppConstants.STATE_IDLE, mCtrl.state)
        assertTrue(mCtrl.getWordMeta().isEmpty())
        assertTrue(mCtrl.getChunks().isEmpty())
    }

    @Test
    fun unsupportedBrowserAndEmptyContentAndLazyFlush() {
        val ui = FakeUi()
        val unsupportedCtrl = TtsController(
            TtsSessionState(),
            ui,
            FakeDom("Hello"),
            FakeSpeech(isSupported = false),
            FakeScheduler()
        ) { null }
        unsupportedCtrl.togglePlayPause()
        assertEquals(AppConstants.STATE_IDLE, unsupportedCtrl.state)
        assertTrue(ui.statuses.any { it.second == "error" && it.first.contains("not supported", ignoreCase = true) })

        val uiEmpty = FakeUi()
        val emptyCtrl = TtsController(
            TtsSessionState(),
            uiEmpty,
            FakeDom(""),
            FakeSpeech(),
            FakeScheduler()
        ) { null }
        emptyCtrl.startSpeech(0)
        assertEquals(AppConstants.STATE_IDLE, emptyCtrl.state)
        assertTrue(uiEmpty.statuses.any { it.second == "info" && it.first.contains("No text content", ignoreCase = true) })

        // Lazy mode invokes flushRender when reaching end of currently available chunks
        var flushed = false
        val lazyDom = FakeDom("First chunk second chunk").apply {
            lazyMode = true
            allLazyTexts = listOf("First chunk ")
        }
        val lazySpeech = FakeSpeech()
        val lazyCtrl = TtsController(TtsSessionState(), FakeUi(), lazyDom, lazySpeech, FakeScheduler()) {
            {
                flushed = true
                lazyDom.allLazyTexts = listOf("First chunk ", "second chunk")
            }
        }
        lazyCtrl.startSpeech(0)
        assertEquals(listOf("First chunk "), lazySpeech.spoken)
        lazySpeech.lastCallbacks!!.onEnd()
        assertTrue(flushed, "Expected lazy TTS to invoke flushRender when more streamed chunks may exist")
        assertEquals(listOf("First chunk ", "second chunk"), lazySpeech.spoken)
    }

    @Test
    fun voiceNormalizationVoicesChangedPollStopAndPausedUtteranceRestart() {
        // BCP-47 locale matching handles underscores and case differences
        val localeVoices = listOf(
            VoiceInfo("US", "en-US", "us-1", false),
            VoiceInfo("FR", "fr_FR", "fr-1", true)
        )
        assertEquals(0, TtsCore.resolveVoiceIndex(localeVoices, "", "en_us"))
        assertEquals(0, TtsCore.resolveVoiceIndex(localeVoices, "", "EN_GB"))
        assertEquals(1, TtsCore.resolveVoiceIndex(localeVoices, "", "fr-CA"))

        // onvoiceschanged clears active voice poll interval immediately
        val pollSched = FakeScheduler()
        val pollSpeech = FakeSpeech().apply { voiceList = emptyList() }
        val pollDom = FakeDom("Hello world")
        val pollCtrl = TtsController(TtsSessionState(), FakeUi(), pollDom, pollSpeech, pollSched) { null }
        pollCtrl.initVoices()
        assertEquals(1, pollSched.intervals.size)
        pollSpeech.voiceList = listOf(VoiceInfo("US", "en-US", "us-1", true))
        pollSpeech.onVoicesChangedCallback!!.invoke()
        assertEquals(1, pollDom.voiceUiUpdates)
        assertEquals(0, pollSched.intervals.size)

        // Desktop short pause where browser ended/dropped the utterance restarts instead of calling synth.resume()
        val sched = FakeScheduler()
        val speech = FakeSpeech()
        val session = TtsSessionState(isMobile = false)
        val ctrl = TtsController(session, FakeUi(), FakeDom("One two three"), speech, sched) { null }
        ctrl.startSpeech(0)
        ctrl.pauseTTS()
        speech.lastCallbacks!!.onEnd()
        speech.isSpeaking = false
        sched.now += 1_000
        val speaksAfterEnd = speech.spoken.size
        val resumesAfterEnd = speech.resumeCalls
        ctrl.resumeTTS()
        assertEquals(speaksAfterEnd + 1, speech.spoken.size)
        assertEquals(resumesAfterEnd, speech.resumeCalls)

        // Even without onEnd(), !speech.isSpeaking on resume forces clean restart
        ctrl.pauseTTS()
        speech.isSpeaking = false
        sched.now += 500
        val speaksBeforeDroppedResume = speech.spoken.size
        val resumesBeforeDroppedResume = speech.resumeCalls
        ctrl.resumeTTS()
        assertEquals(speaksBeforeDroppedResume + 1, speech.spoken.size)
        assertEquals(resumesBeforeDroppedResume, speech.resumeCalls)
    }

    @Test
    fun lazyInlineChunkTextAvoidsFullTextMaterializationAndSupportsPrePlayHover() {
        val chunkTexts = listOf("Alpha beta ", "gamma delta ", "epsilon zeta")
        val fullWords = ArrayList<WordSpanRange>()
        var offset = 0
        for ((ci, part) in chunkTexts.withIndex()) {
            var pos = 0
            while (pos < part.length) {
                while (pos < part.length && part[pos] == ' ') pos += 1
                if (pos >= part.length) break
                val start = pos
                while (pos < part.length && part[pos] != ' ') pos += 1
                fullWords.add(WordSpanRange(offset + start, offset + pos, fullWords.size, ci))
            }
            offset += part.length
        }

        val indexedEntries = ArrayList<LazyIndexedChunk>()
        val indexedWords = ArrayList<WordSpanRange>()
        var lazyInitialized = false
        var nextChunkToIndex = 0

        fun indexOne(): LazyIndexedChunk? {
            if (nextChunkToIndex >= chunkTexts.size) return null
            val ci = nextChunkToIndex++
            val part = chunkTexts[ci]
            val start = indexedEntries.lastOrNull()?.endCharOffset ?: 0
            val entry = LazyIndexedChunk(start, start + part.length, text = part)
            indexedEntries.add(entry)
            indexedWords.addAll(fullWords.filter { it.chunkIndex == ci })
            return entry
        }

        val inlineLazyDom = object : TtsDomBridge {
            override fun hasReaderContent(): Boolean = true
            override fun prepareTokenization(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot {
                lazyInitialized = true
                while (indexedWords.size <= targetWordIndex && nextChunkToIndex < chunkTexts.size) {
                    indexOne()
                }
                return TokenizationSnapshot(indexedWords, "")
            }
            override fun isLazyMode(): Boolean = lazyInitialized
            override fun getLazyChunkEntries(): List<LazyIndexedChunk> = indexedEntries
            override fun hasMoreLazyChunks(): Boolean = nextChunkToIndex < chunkTexts.size
            override fun indexNextLazyChunk(): LazyIndexedChunk? = indexOne()
            override fun indexUpToWord(targetWordIndex: Int, flushRender: (() -> Unit)?): TokenizationSnapshot {
                while (indexedWords.size <= targetWordIndex && nextChunkToIndex < chunkTexts.size) {
                    indexOne()
                }
                return TokenizationSnapshot(indexedWords, "")
            }
            override fun preTokenizeChunkElement(chunkElement: Any): Boolean {
                lazyInitialized = true
                // Simulate hovering chunk 1 before playback starts (indexes chunks 0 and 1)
                if (nextChunkToIndex < 2) {
                    while (nextChunkToIndex < 2) indexOne()
                    return true
                }
                return false
            }
            override fun findWordIndexAtPoint(chunkElement: Any?, clientX: Double, clientY: Double): Int? = 2
            override fun highlightWord(wordIndex: Int, prevWordIndex: Int) = Unit
            override fun clearHighlight(prevWordIndex: Int) = Unit
            override fun clearTokenization() {
                lazyInitialized = false
                indexedEntries.clear()
                indexedWords.clear()
                nextChunkToIndex = 0
            }
            override fun updatePlaybackUi(state: String, isListenOpen: Boolean) = Unit
            override fun updateVoicesUi(voices: List<VoiceInfo>, selectedValue: String) = Unit
            override fun getSelectedVoiceValue(): String = "us-1"
            override fun getVoiceRateValue(): String = "1.0"
            override fun setVoiceRateUi(rate: Double, label: String) = Unit
            override fun getUserLanguage(): String = "en-US"
        }

        val speech = FakeSpeech()
        val ctrl = TtsController(TtsSessionState(), FakeUi(), inlineLazyDom, speech, FakeScheduler()) { null }

        // Pre-play hover initializes lazy mode and indexes chunks 0..1 without fullText concatenation
        assertTrue(ctrl.preTokenizeChunkElement("chunk-1"))
        assertEquals("", ctrl.session.fullSpokenText)
        assertEquals(4, ctrl.getWordMeta().size)

        // Starting from word 2 ("gamma" in chunk 1) speaks chunk 1 then chains cleanly into chunk 2
        ctrl.startSpeech(2)
        assertEquals(listOf("gamma delta "), speech.spoken)
        speech.lastCallbacks!!.onEnd()
        assertEquals(listOf("gamma delta ", "epsilon zeta"), speech.spoken)
        speech.lastCallbacks!!.onEnd()
        assertEquals(AppConstants.STATE_IDLE, ctrl.state)
    }
}
