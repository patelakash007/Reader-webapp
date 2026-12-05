package io.reader.e2e

import io.reader.e2e.harness.LocalPwaServer
import io.reader.e2e.harness.PlaywrightSupport
import io.reader.e2e.harness.SessionOptions
import io.reader.e2e.harness.TestFixtures
import io.reader.e2e.harness.TtsMockMode
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@Tag("e2e")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReaderAppE2eTest {

    private lateinit var server: LocalPwaServer

    @BeforeAll
    fun setUp() {
        server = LocalPwaServer.startDefault()
    }

    @AfterAll
    fun tearDown() {
        if (::server.isInitialized) server.close()
    }

    @Test
    fun `F1 input validation, clear button, single status banner, and 1M char limit`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop()).use { session ->
            session.open()
            val page = session.page

            // Empty submit shows error status
            assertEquals("none", page.evaluate("() => getComputedStyle(document.getElementById('clearBtn')).display"))
            page.locator("#readBtn").click()
            session.waitForText("#statusMessage", TestFixtures.MSG_PASTE_FIRST)
            assertTrue(page.locator("#statusMessage").getAttribute("class")!!.contains("error"))

            // Typing shows Clear button; clicking Clear resets and announces success
            page.locator("#pasteArea").fill("Hello Reader")
            assertEquals("inline-flex", page.evaluate("() => document.getElementById('clearBtn').style.display"))
            page.locator("#clearBtn").click()
            assertEquals("", page.locator("#pasteArea").inputValue())
            session.waitForText("#statusMessage", TestFixtures.MSG_TEXT_CLEARED)
            assertEquals("none", page.evaluate("() => document.getElementById('clearBtn').style.display"))

            // Over 1,000,000 chars rejected gracefully
            page.evaluate(
                """() => {
                    const el = document.getElementById('pasteArea');
                    el.value = 'a'.repeat(1000001);
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                }"""
            )
            page.locator("#readBtn").click()
            session.waitForText("#statusMessage", "1,000,000")
            assertFalse(page.evaluate("() => document.getElementById('readerView').classList.contains('active')") as Boolean)

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F2 F3 rich GFM rendering, table alignment, smart headings, and reserved DOM ID collision avoidance`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop()).use { session ->
            session.openAndRead(TestFixtures.RICH_GFM_MARKDOWN)
            val page = session.page

            // Headings h1..h6 + setext
            for (level in 1..6) {
                assertTrue(page.locator("#readerContent h$level").count() >= 1, "Expected h$level")
            }
            assertTrue(page.locator("#readerContent em").count() >= 2)
            assertTrue(page.locator("#readerContent strong").count() >= 2)
            assertTrue(page.locator("#readerContent del").count() >= 1)
            assertTrue(page.locator("#readerContent pre code.language-kotlin").count() == 1)
            assertTrue(page.locator("#readerContent blockquote").count() >= 1)
            assertTrue(page.locator("#readerContent ol[start='3']").count() == 1)
            assertTrue(page.locator("#readerContent input[type='checkbox'][disabled]").count() == 2)
            assertTrue(page.locator("#readerContent hr").count() >= 1)
            assertTrue(page.locator("#readerContent .table-wrap table").count() == 1)

            // Verify GFM computed table alignment
            val centerAlign = page.evaluate("() => getComputedStyle(document.querySelector('#readerContent th[align=\"center\"]')).textAlign")
            val rightAlign = page.evaluate("() => getComputedStyle(document.querySelector('#readerContent td[align=\"right\"]')).textAlign")
            assertEquals("center", centerAlign)
            assertEquals("right", rightAlign)

            // Verify safe links and image placeholder (zero <img> tags)
            assertEquals(0, page.locator("#readerContent img").count())
            assertTrue(page.locator("#readerContent").innerText().contains("[Image: System diagram]"))
            assertTrue(page.locator("#readerContent a[href='https://example.com/reference']").count() == 1)

            // Now test Smart Headings + Reserved DOM IDs
            session.goBackToInput()
            session.pasteAndRead(TestFixtures.SMART_HEADINGS_AND_IDS_MARKDOWN)
            assertTrue(page.locator("#readerContent h2#introduction").count() == 1)
            assertTrue(page.locator("#readerContent h2#chapter-one-overview").count() == 1)
            // Exclusions must remain paragraphs
            val pTexts = page.locator("#readerContent p").allInnerTexts()
            assertTrue(pTexts.any { it.contains("PLEASE READ CAREFULLY") })
            assertTrue(pTexts.any { it.contains("WARNING SYSTEM HOT") })
            assertTrue(pTexts.any { it.contains("CPU AND GPU") })
            // Reserved IDs must NOT duplicate app-shell element IDs
            for (reserved in listOf("toolbar", "app", "readerContent", "loader")) {
                assertEquals(1, page.locator("[id='$reserved']").count(), "Duplicate DOM id detected for $reserved")
            }

            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F4 XSS sanitization and ReDoS pathological resilience`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop()).use { session ->
            session.openAndRead(TestFixtures.XSS_ADVERSARIAL_MARKDOWN)
            val page = session.page

            assertEquals(null, page.evaluate("() => window.__xssExecuted ?? null"))
            assertEquals(0, page.locator("#readerContent script, #readerContent img, #readerContent svg, #readerContent iframe").count())
            assertEquals(0, page.locator("#readerContent a[href^='javascript:'], #readerContent a[href^='data:'], #readerContent a[href^='//']").count())
            assertTrue(page.locator("#readerContent a[href='https://example.com/search?q=a&b=1%20c'][rel='noopener noreferrer']").count() == 1)
            assertTrue(page.locator("#readerContent a[href='mailto:reader@example.com']").count() == 1)
            assertTrue(page.locator("#readerContent a[href='#security-audit-sample']").count() == 1)

            // ReDoS pathological input must render promptly without freezing
            session.goBackToInput()
            val start = System.currentTimeMillis()
            session.pasteAndRead(TestFixtures.REDOS_PATHOLOGICAL_MARKDOWN)
            val elapsed = System.currentTimeMillis() - start
            assertTrue(elapsed < 4_000, "Pathological Markdown took ${elapsed}ms")
            assertTrue(page.locator("#readerContent h1").count() == 1)

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F5 F10 large document streaming, lazy TTS tokenization, hover-ahead preservation, and audio bar lifecycle`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop(ttsMockMode = TtsMockMode.NORMAL)).use { session ->
            val largeDoc = TestFixtures.generateChunkedDoc(42_000)
            session.openAndRead(largeDoc)
            val page = session.page

            // Wait for streaming chunks to mount
            page.waitForFunction("() => document.querySelectorAll('#readerContent .reader-chunk').length >= 2")
            assertTrue(page.locator("#readerContent .reader-chunk").count() >= 2)
            // Lazy tokenization: zero .tts-word spans before TTS starts
            assertEquals(0, page.locator("#readerContent .tts-word").count())

            // Scroll progress bar advances on scroll
            page.evaluate("() => window.scrollTo(0, document.documentElement.scrollHeight)")
            page.waitForFunction("() => document.getElementById('progressBar').style.transform !== 'scaleX(0)'")

            // Open Speech (TTS) section and verify voices populated + deduplicated
            session.expandAccordionSection("listen")
            assertTrue(page.locator("#readerContent").getAttribute("class")!!.contains("tts-interactive"))
            assertEquals(3, page.locator("#voiceSelect option").count(), "Expected 3 deduplicated mock voices")

            // Start TTS
            page.locator("#ttsBtn").click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_SPEAKING)
            assertTrue(page.locator("#audioPlayerBar").getAttribute("class")!!.contains("active"))
            assertEquals("false", page.locator("#audioPlayerBar").getAttribute("aria-hidden"))
            assertTrue(page.locator("#readerContent .tts-word").count() > 0)

            // Cycle speed chip 1.0x -> 1.2x
            page.locator("#audioSpeedBtn").click()
            assertEquals("1.2x", page.locator("#audioSpeedBtn").innerText().trim())
            assertEquals("1.2x", page.locator("#voiceRateVal").innerText().trim())

            // Pause & Resume
            page.locator("#audioPlayPauseBtn").click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_PAUSED)
            page.locator("#audioPlayPauseBtn").click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_SPEAKING)

            // Stop returns to idle
            page.locator("#audioStopBtn").click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_READY)
            assertFalse(page.locator("#audioPlayerBar").getAttribute("class")!!.contains("active"))
            assertEquals("true", page.locator("#audioPlayerBar").getAttribute("aria-hidden"))

            // Go back preserves pasted text and resets progress bar
            session.goBackToInput()
            assertEquals(largeDoc, page.locator("#pasteArea").inputValue())
            assertEquals("scaleX(0)", page.evaluate("() => document.getElementById('progressBar').style.transform"))

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F10 TTS sync error recovery and unsupported browser resilience`() {
        // SYNC_ERROR mode: speak() throws DOMException('NotAllowedError') synchronously
        PlaywrightSupport.newSession(server, SessionOptions.desktop(ttsMockMode = TtsMockMode.SYNC_ERROR)).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page
            session.expandAccordionSection("listen")
            page.locator("#ttsBtn").click()
            session.waitForText("#readerStatusMessage", TestFixtures.MSG_TTS_PERMISSION_DENIED)
            assertEquals(TestFixtures.AUDIO_READY, page.locator("#audioStatusText").textContent()?.trim())
            assertFalse(page.locator("#audioPlayerBar").getAttribute("class")!!.contains("active"))
            session.assertNoConsoleOrPageErrors()
        }

        // UNSUPPORTED mode: no speechSynthesis on window
        PlaywrightSupport.newSession(server, SessionOptions.desktop(ttsMockMode = TtsMockMode.UNSUPPORTED)).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page
            session.expandAccordionSection("listen")
            page.locator("#ttsBtn").click()
            session.waitForText("#readerStatusMessage", TestFixtures.MSG_TTS_UNSUPPORTED)
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F6 F7 F8 themes, cross-mode wrap, typography, exclusive accordion, and Escape cascade`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop()).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page

            // Default Claude light theme
            assertTrue(page.evaluate("() => document.body.classList.contains('theme-claude')") as Boolean)
            assertEquals("#faf8f5", page.evaluate("() => document.querySelector('meta[name=\"theme-color\"]').getAttribute('content')"))

            // Cross-mode wrap backwards from Claude (Light 0) -> Ink (Dark 9)
            page.locator("#arrowLeft").click()
            session.waitForText("#themeSettingsSummary", "Ink, Dark")
            assertTrue(page.evaluate("() => document.body.classList.contains('theme-ink')") as Boolean)
            assertEquals("#0f172a", page.evaluate("() => document.querySelector('meta[name=\"theme-color\"]').getAttribute('content')"))

            // Cross-mode wrap forwards from Ink (Dark 9) -> Claude (Light 0)
            page.locator("#arrowRight").click()
            session.waitForText("#themeSettingsSummary", "Claude, Light")

            // Exclusive accordion: opening Text closes Theme
            session.expandAccordionSection("text")
            assertFalse(page.evaluate("() => document.querySelector('[data-settings-section=\"theme\"]').classList.contains('is-open')") as Boolean)
            assertTrue(page.evaluate("() => document.querySelector('[data-settings-section=\"text\"]').classList.contains('is-open')") as Boolean)

            // Typography controls
            page.locator("[data-size='xl']").click()
            assertTrue(page.evaluate("() => document.getElementById('readerContent').classList.contains('fs-xl')") as Boolean)
            page.evaluate(
                """() => {
                    const lh = document.getElementById('lineHeightInput');
                    lh.value = '2.2';
                    lh.dispatchEvent(new Event('input', { bubbles: true }));
                }"""
            )
            assertEquals("2.20", page.locator("#lineHeightVal").innerText().trim())

            // Escape cascade: first blurs focused toolbar control, next goes back to input
            page.locator("#lineHeightInput").focus()
            page.keyboard().press("Escape")
            assertTrue(page.evaluate("() => document.getElementById('readerView').classList.contains('active')") as Boolean)
            assertFalse(page.evaluate("() => document.activeElement === document.getElementById('lineHeightInput')") as Boolean)
            page.keyboard().press("Escape")
            page.waitForFunction("() => !document.getElementById('readerView').classList.contains('active')")

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F9 mobile bottom sheet dialog, focus trap including fixed FAB, margin cap, and resize sync`() {
        PlaywrightSupport.newSession(server, SessionOptions.mobile()).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page

            session.openMobileSheet()
            assertEquals("dialog", page.locator("#toolbar").getAttribute("role"))
            assertEquals("true", page.locator("#toolbar").getAttribute("aria-modal"))
            assertTrue(page.evaluate("() => document.body.classList.contains('mobile-sheet-active')") as Boolean)
            assertTrue(page.evaluate("() => document.documentElement.scrollWidth <= window.innerWidth") as Boolean)

            // Verify FAB clearance above mobile sheet
            val clearanceOk = page.evaluate(
                """() => {
                    const fab = document.getElementById('mobileFab').getBoundingClientRect();
                    const tb = document.getElementById('toolbar').getBoundingClientRect();
                    return fab.bottom <= tb.top + 8;
                }"""
            ) as Boolean
            assertTrue(clearanceOk, "Expected mobile Close FAB to sit above toolbar sheet")

            // Shift+Tab from first focusable wraps to fixed #mobileFab
            page.keyboard().press("Shift+Tab")
            assertEquals("mobileFab", page.evaluate("() => document.activeElement?.id"))

            // Expand Text section and check mobile margin cap (390 * 0.14 = 54px)
            session.expandAccordionSection("text")
            page.evaluate(
                """() => {
                    const m = document.getElementById('marginInput');
                    m.value = '80';
                    m.dispatchEvent(new Event('input', { bubbles: true }));
                }"""
            )
            assertEquals("54px", page.locator("#marginVal").innerText().trim())

            // Resize to desktop strips mobile overlay state and unclamps margin to 80px
            page.setViewportSize(1365, 900)
            page.waitForFunction("() => !document.getElementById('toolbar').classList.contains('expanded')")
            assertFalse(page.evaluate("() => document.body.classList.contains('mobile-sheet-active')") as Boolean)
            assertEquals("80px", page.locator("#marginVal").innerText().trim())

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `F11 offline Service Worker reload, cache-miss refill, and non-canonical 404 work at root and subpath`() {
        for (mount in listOf(LocalPwaServer.Mount.ROOT, LocalPwaServer.Mount.SUBPATH)) {
            PlaywrightSupport.newSession(server, SessionOptions.desktop(mount = mount)).use { session ->
                session.open()
                assertTrue(session.waitForServiceWorkerReady(), "SW failed to activate on $mount")

                // Verify manifest and all PWA icons are reachable under this mount
                val manifestStatus = session.page.evaluate(
                    "async () => (await fetch('./manifest.webmanifest')).status"
                ) as Number
                assertEquals(200, manifestStatus.toInt(), "manifest.webmanifest should be reachable on $mount")
                for (iconPath in TestFixtures.MANIFEST_ICONS) {
                    val iconStatus = session.page.evaluate(
                        "async (p) => (await fetch('./' + p)).status",
                        iconPath
                    ) as Number
                    assertEquals(200, iconStatus.toInt(), "Icon $iconPath should be reachable on $mount")
                }

                // Reload once online so SW controls the client
                session.page.reload()
                session.page.waitForLoadState(com.microsoft.playwright.options.LoadState.NETWORKIDLE)

                // Verify app-shell cache miss (credentials = undefined, not null) refetches & refills cache cleanly
                val cacheMissStatus = session.page.evaluate(
                    """async () => {
                        const keys = await caches.keys();
                        for (const k of keys) {
                            const c = await caches.open(k);
                            await c.delete(new URL('./style.css', location.href).href);
                        }
                        const resp = await fetch('./style.css');
                        return resp.status;
                    }"""
                ) as Number
                assertEquals(200, cacheMissStatus.toInt(), "Expected 200 on SW app-shell cache miss for $mount")

                // Verify non-canonical in-scope navigation returns 404 cleanly instead of crashing/hanging in SW
                val missingUrl = "${session.baseUrl}missing-page"
                val missingResp = session.page.navigate(missingUrl)
                assertEquals(404, missingResp?.status(), "Expected 404 for non-canonical navigation on $mount")
                assertTrue(session.pageErrors.isEmpty(), "Unexpected page errors on 404 navigation: ${session.pageErrors}")
                // Chromium logs a console error for the intentional 404 response; clear it before offline checks
                session.clearCapturedErrors()

                // Return to app shell, go offline, and verify offline reload succeeds
                session.open()
                session.context.setOffline(true)
                session.page.reload()
                session.page.locator("#pasteArea").waitFor()
                session.pasteAndRead("# Offline Works\n\nServed purely from Kotlin Service Worker on $mount.")
                assertTrue(session.page.locator("#readerContent h1").innerText().contains("Offline Works"))

                session.assertZeroPersistence()
                session.assertNoConsoleOrPageErrors()
            }
        }
    }

    @Test
    fun `click-to-speak starts from clicked word, tracks boundaries, ignores links, and supports NO_BOUNDARY fallback`() {
        val md = """
            # Reading Companion

            First paragraph introduces [Anchor Link](#reading-companion) inside prose.

            Second paragraph starts with target word beacon for click testing.
        """.trimIndent()

        PlaywrightSupport.newSession(server, SessionOptions.desktop(ttsMockMode = TtsMockMode.NORMAL)).use { session ->
            session.openAndRead(md)
            val page = session.page

            session.expandAccordionSection("listen")

            // Click directly on the second paragraph (triggers lazy tokenization + click-to-speak)
            val secondPara = page.locator("#readerContent p").nth(1)
            secondPara.click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_SPEAKING)

            val speaksAfterClick = session.ttsMockLog().filter { it["type"] == "speak" }
            assertTrue(speaksAfterClick.isNotEmpty(), "Expected speak() call on click-to-speak")
            val spokenText = speaksAfterClick.last()["text"] as String
            assertFalse(
                spokenText.startsWith("Reading Companion"),
                "Click-to-speak on second paragraph should not restart from document beginning: $spokenText"
            )

            // Fire word boundary event and verify active word highlight updates
            val wordOffset = spokenText.indexOf("beacon")
            if (wordOffset >= 0) {
                session.ttsFireBoundary(wordOffset)
                page.waitForFunction("() => (document.querySelector('#readerContent .tts-word.active')?.textContent || '') === 'beacon'")
            }

            // Clicking an anchor link inside readerContent must NOT hijack and trigger another speak()
            val speakCountBeforeLink = session.ttsMockLog().count { it["type"] == "speak" }
            page.locator("#readerContent a[href='#reading-companion']").click()
            assertEquals(
                speakCountBeforeLink,
                session.ttsMockLog().count { it["type"] == "speak" },
                "Clicking an in-document link must not trigger click-to-speak"
            )

            session.assertNoConsoleOrPageErrors()
        }

        // NO_BOUNDARY mode: browser never fires onboundary; estimate timer must still highlight words
        PlaywrightSupport.newSession(server, SessionOptions.desktop(ttsMockMode = TtsMockMode.NO_BOUNDARY)).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page
            session.expandAccordionSection("listen")
            page.locator("#ttsBtn").click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_SPEAKING)
            page.waitForFunction("() => document.querySelector('#readerContent .tts-word.active') !== null")
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `TTS async error recovery, dynamic voice updates, and mid-playback voice switch`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop(ttsMockMode = TtsMockMode.NORMAL)).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page

            session.expandAccordionSection("listen")
            page.locator("#ttsBtn").click()
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_SPEAKING)

            // Switching voice during active playback restarts speech with the chosen voiceURI
            page.locator("#voiceSelect").selectOption("mock-fr-fr-1")
            page.waitForFunction(
                "() => (window.__ttsMockLog || []).some(e => e.type === 'speak' && e.voiceURI === 'mock-fr-fr-1')"
            )

            // Async synthesis-failed error displays error banner and returns cleanly to idle
            session.ttsFireError("synthesis-failed")
            session.waitForText("#readerStatusMessage", TestFixtures.MSG_TTS_STOPPED_UNEXPECTEDLY)
            session.waitForText("#audioStatusText", TestFixtures.AUDIO_READY)
            assertFalse(page.locator("#audioPlayerBar").getAttribute("class")!!.contains("active"))

            // Dynamic voiceschanged updates #voiceSelect options
            session.ttsSetVoices(
                listOf(
                    mapOf("name" to "German Studio", "lang" to "de-DE", "voiceURI" to "mock-de-1", "default" to true),
                    mapOf("name" to "Japanese Clear", "lang" to "ja-JP", "voiceURI" to "mock-ja-1", "default" to false)
                )
            )
            page.waitForFunction("() => document.querySelectorAll('#voiceSelect option').length === 2")
            assertTrue(page.locator("#voiceSelect").innerText().contains("German Studio"))

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `global preset arrow shortcuts, form-control isolation, dark mode toggle, and typography sliders`() {
        PlaywrightSupport.newSession(server, SessionOptions.desktop()).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page

            // Global ArrowRight switches Claude -> Zen and displays gesture hint
            page.locator("#readerContent").focus()
            page.keyboard().press("ArrowRight")
            session.waitForText("#themeSettingsSummary", "Zen, Light")
            assertTrue(page.locator("#gestureHintText").innerText().contains("Zen"))

            // Focusing a toolbar range input isolates ArrowRight so presets do NOT change
            session.expandAccordionSection("text")
            page.locator("#lineHeightInput").focus()
            page.keyboard().press("ArrowRight")
            assertEquals("Zen, Light", page.locator("#themeSettingsSummary").innerText().trim())

            // Letter spacing slider and font size buttons update styles and aria-pressed
            page.evaluate(
                """() => {
                    const ls = document.getElementById('letterSpacingInput');
                    ls.value = '0.05';
                    ls.dispatchEvent(new Event('input', { bubbles: true }));
                }"""
            )
            assertEquals("0.05em", page.locator("#letterSpacingVal").innerText().trim())
            page.locator("[data-size='small']").click()
            assertEquals("true", page.locator("[data-size='small']").getAttribute("aria-pressed"))
            assertEquals("false", page.locator("[data-size='medium']").getAttribute("aria-pressed"))

            // Mode switch Light -> Dark -> Light
            session.selectMode(dark = true)
            session.waitForText("#themeSettingsSummary", "Night, Dark")
            assertTrue(page.evaluate("() => document.body.classList.contains('theme-dark')") as Boolean)
            session.selectMode(dark = false)
            session.waitForText("#themeSettingsSummary", "Claude, Light")
            assertTrue(page.evaluate("() => document.body.classList.contains('theme-claude')") as Boolean)

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }

    @Test
    fun `mobile bottom sheet closes via backdrop, handle, and Escape restoring focus`() {
        PlaywrightSupport.newSession(server, SessionOptions.mobile()).use { session ->
            session.openAndRead(TestFixtures.SIMPLE_ARTICLE_MARKDOWN)
            val page = session.page

            // 1. Close via backdrop click
            session.openMobileSheet()
            page.locator("#sheetBackdrop").click(com.microsoft.playwright.Locator.ClickOptions().setForce(true))
            page.waitForFunction("() => !document.getElementById('toolbar').classList.contains('expanded')")
            assertFalse(page.evaluate("() => document.body.classList.contains('mobile-sheet-active')") as Boolean)

            // 2. Close via bottom sheet handle click
            session.openMobileSheet()
            page.locator("#bottomSheetHandle").click()
            page.waitForFunction("() => !document.getElementById('toolbar').classList.contains('expanded')")

            // 3. Close via Escape key without leaving readerView
            session.openMobileSheet()
            page.keyboard().press("Escape")
            page.waitForFunction("() => !document.getElementById('toolbar').classList.contains('expanded')")
            assertTrue(page.evaluate("() => document.getElementById('readerView').classList.contains('active')") as Boolean)

            session.assertZeroPersistence()
            session.assertNoConsoleOrPageErrors()
        }
    }
}
