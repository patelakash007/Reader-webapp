package io.reader.e2e.harness

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.PlaywrightException
import com.microsoft.playwright.options.LoadState
import com.microsoft.playwright.options.ReducedMotion
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

enum class TtsMockMode {
    NONE,
    NORMAL,
    NO_BOUNDARY,
    SYNC_ERROR,
    UNSUPPORTED
}

data class SessionOptions(
    val mount: LocalPwaServer.Mount = LocalPwaServer.Mount.ROOT,
    val viewportWidth: Int = 1365,
    val viewportHeight: Int = 900,
    val isMobile: Boolean = false,
    val hasTouch: Boolean = false,
    val deviceScaleFactor: Double = if (isMobile) 2.0 else 1.0,
    val ttsMockMode: TtsMockMode = TtsMockMode.NORMAL,
    val reducedMotion: Boolean = false,
    val locale: String = "en-US"
) {
    companion object {
        fun desktop(
            mount: LocalPwaServer.Mount = LocalPwaServer.Mount.ROOT,
            ttsMockMode: TtsMockMode = TtsMockMode.NORMAL,
            reducedMotion: Boolean = false,
            locale: String = "en-US"
        ) = SessionOptions(
            mount = mount,
            viewportWidth = 1365,
            viewportHeight = 900,
            isMobile = false,
            hasTouch = false,
            deviceScaleFactor = 1.0,
            ttsMockMode = ttsMockMode,
            reducedMotion = reducedMotion,
            locale = locale
        )

        fun mobile(
            mount: LocalPwaServer.Mount = LocalPwaServer.Mount.ROOT,
            ttsMockMode: TtsMockMode = TtsMockMode.NORMAL,
            reducedMotion: Boolean = false,
            locale: String = "en-US"
        ) = SessionOptions(
            mount = mount,
            viewportWidth = 390,
            viewportHeight = 844,
            isMobile = true,
            hasTouch = true,
            deviceScaleFactor = 2.0,
            ttsMockMode = ttsMockMode,
            reducedMotion = reducedMotion,
            locale = locale
        )
    }
}

object PlaywrightSupport {
    private val lock = Any()
    @Volatile
    private var playwrightInstance: Playwright? = null
    @Volatile
    private var browserInstance: Browser? = null
    private var shutdownHookRegistered = false

    private val explicitOverrideVars = listOf(
        "BROWSER_EXE",
        "PLAYWRIGHT_CHROMIUM_EXECUTABLE",
        "CHROMIUM_EXECUTABLE"
    )

    private val fallbackSystemBrowserPaths = listOf(
        "/usr/bin/google-chrome",
        "/usr/bin/google-chrome-stable",
        "/usr/bin/chromium",
        "/usr/bin/chromium-browser",
        "/usr/bin/microsoft-edge",
        "/snap/bin/chromium"
    )

    fun sharedBrowser(): Browser {
        browserInstance?.let { existing ->
            if (existing.isConnected) return existing
        }
        synchronized(lock) {
            browserInstance?.let { existing ->
                if (existing.isConnected) return existing
            }
            val pw = playwrightInstance ?: Playwright.create().also { playwrightInstance = it }
            val launched = launchChromium(pw)
            browserInstance = launched

            if (!shutdownHookRegistered) {
                shutdownHookRegistered = true
                Runtime.getRuntime().addShutdownHook(Thread({
                    synchronized(lock) {
                        runCatching { browserInstance?.close() }
                        runCatching { playwrightInstance?.close() }
                        browserInstance = null
                        playwrightInstance = null
                    }
                }, "playwright-shutdown-hook"))
            }
            return launched
        }
    }

    fun newSession(
        server: LocalPwaServer,
        options: SessionOptions = SessionOptions.desktop()
    ): AppSession {
        val browser = sharedBrowser()
        val contextOptions = Browser.NewContextOptions()
            .setViewportSize(options.viewportWidth, options.viewportHeight)
            .setIsMobile(options.isMobile)
            .setHasTouch(options.hasTouch)
            .setDeviceScaleFactor(options.deviceScaleFactor)
            .setLocale(options.locale)

        if (options.reducedMotion) {
            contextOptions.setReducedMotion(ReducedMotion.REDUCE)
        }

        val context = browser.newContext(contextOptions)
        buildTtsInitScript(options.ttsMockMode)?.let { script ->
            context.addInitScript(script)
        }

        val page = context.newPage()
        return AppSession(server, context, page, options)
    }

    private fun launchChromium(playwright: Playwright): Browser {
        val headless = System.getProperty("headless")?.toBooleanStrictOrNull() ?: true
        val slowMo = System.getProperty("slowMo")?.toDoubleOrNull()

        fun baseOptions(): BrowserType.LaunchOptions {
            val opts = BrowserType.LaunchOptions()
                .setHeadless(headless)
                .setArgs(listOf("--no-sandbox", "--disable-dev-shm-usage"))
            if (slowMo != null && slowMo > 0.0) {
                opts.setSlowMo(slowMo)
            }
            return opts
        }

        // 1. Explicit Playwright browser overrides (never includes CHROME_EXECUTABLE so managed Chromium takes priority)
        val explicitCandidate = findExplicitOverrideExecutable()
        if (explicitCandidate != null) {
            return playwright.chromium().launch(baseOptions().setExecutablePath(explicitCandidate))
        }

        // 2. Playwright's managed Chromium (uses PLAYWRIGHT_BROWSERS_PATH -> chromium-1255)
        val managedFailure = try {
            return playwright.chromium().launch(baseOptions())
        } catch (ex: PlaywrightException) {
            ex
        }

        // 3. Fallback to CHROME_EXECUTABLE env var or standard Linux Chromium/Chrome paths
        val fallbacks = buildList {
            System.getenv("CHROME_EXECUTABLE")
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let { add(Paths.get(it)) }
            fallbackSystemBrowserPaths.forEach { add(Paths.get(it)) }
        }.distinct()

        for (candidate in fallbacks) {
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                try {
                    return playwright.chromium().launch(baseOptions().setExecutablePath(candidate))
                } catch (_: PlaywrightException) {
                    // Try next fallback candidate
                }
            }
        }

        throw IllegalStateException(
            "Failed to launch Chromium via Playwright managed browsers or system fallbacks.",
            managedFailure
        )
    }

    private fun findExplicitOverrideExecutable(): Path? {
        val candidates = buildList {
            System.getProperty("browserExe")?.trim()?.takeIf(String::isNotEmpty)?.let { add(it) }
            explicitOverrideVars.forEach { envName ->
                System.getenv(envName)?.trim()?.takeIf(String::isNotEmpty)?.let { add(it) }
            }
        }
        return candidates
            .map { Paths.get(it) }
            .firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }
    }

    internal fun buildTtsInitScript(mode: TtsMockMode): String? = when (mode) {
        TtsMockMode.NONE -> null
        TtsMockMode.UNSUPPORTED -> """
            (() => {
              const names = ['speechSynthesis', 'SpeechSynthesisUtterance'];
              for (const name of names) {
                let obj = window;
                while (obj) {
                  if (Object.prototype.hasOwnProperty.call(obj, name)) {
                    try {
                      delete obj[name];
                    } catch (_) {}
                  }
                  obj = Object.getPrototypeOf(obj);
                }
                if (name in window) {
                  try {
                    Object.defineProperty(window, name, {
                      value: undefined,
                      configurable: true,
                      writable: true
                    });
                  } catch (_) {}
                }
              }
            })();
        """.trimIndent()

        TtsMockMode.NORMAL, TtsMockMode.NO_BOUNDARY, TtsMockMode.SYNC_ERROR -> {
            val modeName = mode.name
            """
            (() => {
              const MODE = '$modeName';
              const log = [];
              let voices = [
                { name: 'English US Default', lang: 'en-US', voiceURI: 'mock-en-us-1', default: true },
                { name: 'English US Default', lang: 'en-US', voiceURI: 'mock-en-us-dup', default: false },
                { name: 'English UK', lang: 'en-GB', voiceURI: 'mock-en-gb-1', default: false },
                { name: 'French France', lang: 'fr-FR', voiceURI: 'mock-fr-fr-1', default: false }
              ];
              let currentUtterance = null;
              let pendingTimers = [];
              const listeners = { voiceschanged: [] };

              function clearPendingTimers() {
                for (const id of pendingTimers) {
                  clearTimeout(id);
                }
                pendingTimers = [];
              }

              class MockSpeechSynthesisUtterance {
                constructor(text = '') {
                  this.text = String(text ?? '');
                  this.voice = null;
                  this.lang = '';
                  this.rate = 1;
                  this.pitch = 1;
                  this.volume = 1;
                  this.onstart = null;
                  this.onboundary = null;
                  this.onend = null;
                  this.onerror = null;
                  this.onpause = null;
                  this.onresume = null;
                }
              }

              const synth = {
                speaking: false,
                paused: false,
                pending: false,
                onvoiceschanged: null,
                getVoices() {
                  return voices.slice();
                },
                addEventListener(type, fn) {
                  if (type === 'voiceschanged' && typeof fn === 'function') {
                    listeners.voiceschanged.push(fn);
                  }
                },
                removeEventListener(type, fn) {
                  if (type === 'voiceschanged') {
                    const idx = listeners.voiceschanged.indexOf(fn);
                    if (idx >= 0) listeners.voiceschanged.splice(idx, 1);
                  }
                },
                speak(utterance) {
                  clearPendingTimers();
                  if (MODE === 'SYNC_ERROR') {
                    log.push({
                      type: 'speak-error',
                      text: utterance ? utterance.text : '',
                      ts: Date.now()
                    });
                    throw new DOMException('Not allowed', 'NotAllowedError');
                  }
                  currentUtterance = utterance;
                  synth.speaking = true;
                  synth.paused = false;
                  synth.pending = false;
                  log.push({
                    type: 'speak',
                    text: utterance ? utterance.text : '',
                    rate: utterance ? utterance.rate : 1,
                    lang: utterance ? utterance.lang : '',
                    voiceURI: utterance && utterance.voice ? utterance.voice.voiceURI : null,
                    ts: Date.now()
                  });
                  pendingTimers.push(setTimeout(() => {
                    if (currentUtterance === utterance && synth.speaking) {
                      if (typeof utterance.onstart === 'function') {
                        utterance.onstart({ utterance });
                      }
                    }
                  }, 0));
                  if (MODE === 'NORMAL') {
                    pendingTimers.push(setTimeout(() => {
                      if (currentUtterance === utterance && synth.speaking && !synth.paused) {
                        if (typeof utterance.onboundary === 'function') {
                          utterance.onboundary({ name: 'word', charIndex: 0, utterance });
                        }
                      }
                    }, 15));
                  }
                },
                pause() {
                  log.push({ type: 'pause', ts: Date.now() });
                  if (synth.speaking) {
                    synth.paused = true;
                    if (currentUtterance && typeof currentUtterance.onpause === 'function') {
                      currentUtterance.onpause({ utterance: currentUtterance });
                    }
                  }
                },
                resume() {
                  log.push({ type: 'resume', ts: Date.now() });
                  if (synth.speaking) {
                    synth.paused = false;
                    if (currentUtterance && typeof currentUtterance.onresume === 'function') {
                      currentUtterance.onresume({ utterance: currentUtterance });
                    }
                  }
                },
                cancel() {
                  log.push({ type: 'cancel', ts: Date.now() });
                  clearPendingTimers();
                  currentUtterance = null;
                  synth.speaking = false;
                  synth.paused = false;
                  synth.pending = false;
                }
              };

              Object.defineProperty(window, 'SpeechSynthesisUtterance', {
                value: MockSpeechSynthesisUtterance,
                configurable: true,
                writable: true
              });
              Object.defineProperty(window, 'speechSynthesis', {
                value: synth,
                configurable: true,
                writable: true
              });

              window.__ttsMockLog = log;
              window.__ttsMock = {
                log,
                fireBoundary(charIndex, name = 'word') {
                  if (currentUtterance && typeof currentUtterance.onboundary === 'function') {
                    currentUtterance.onboundary({ name, charIndex, utterance: currentUtterance });
                  }
                },
                fireEnd() {
                  if (!currentUtterance) return;
                  clearPendingTimers();
                  const finished = currentUtterance;
                  currentUtterance = null;
                  synth.speaking = false;
                  synth.paused = false;
                  synth.pending = false;
                  if (typeof finished.onend === 'function') {
                    finished.onend({ utterance: finished });
                  }
                },
                fireError(errorCode = 'synthesis-failed') {
                  if (!currentUtterance) return;
                  clearPendingTimers();
                  const failed = currentUtterance;
                  currentUtterance = null;
                  synth.speaking = false;
                  synth.paused = false;
                  synth.pending = false;
                  if (typeof failed.onerror === 'function') {
                    failed.onerror({ error: errorCode, utterance: failed });
                  }
                },
                setVoices(nextVoices) {
                  voices = Array.isArray(nextVoices) ? nextVoices.slice() : [];
                  if (typeof synth.onvoiceschanged === 'function') {
                    synth.onvoiceschanged();
                  }
                  for (const fn of listeners.voiceschanged) {
                    fn();
                  }
                }
              };
            })();
            """.trimIndent()
        }
    }
}

class AppSession(
    val server: LocalPwaServer,
    val context: BrowserContext,
    val page: Page,
    val options: SessionOptions
) : AutoCloseable {

    val baseUrl: String = server.urlFor(options.mount)
    val consoleErrors: MutableList<String> = mutableListOf()
    val pageErrors: MutableList<String> = mutableListOf()

    val allErrors: List<String>
        get() = consoleErrors.map { "[console.error] $it" } + pageErrors.map { "[pageerror] $it" }

    init {
        page.onConsoleMessage { msg ->
            if (msg.type() == "error") {
                consoleErrors.add(msg.text())
            }
        }
        page.onPageError { err ->
            pageErrors.add(err)
        }
    }

    fun clearCapturedErrors() {
        consoleErrors.clear()
        pageErrors.clear()
    }

    fun assertNoConsoleOrPageErrors() {
        val errors = allErrors
        assertTrue(errors.isEmpty()) {
            "Expected zero console/page errors, but captured ${errors.size}:\n${errors.joinToString("\n")}"
        }
    }

    fun assertNoErrors() = assertNoConsoleOrPageErrors()

    fun assertZeroPersistence() {
        @Suppress("UNCHECKED_CAST")
        val state = page.evaluate(
            """() => ({
                ls: window.localStorage.length,
                ss: window.sessionStorage.length,
                cookie: document.cookie
            })"""
        ) as Map<String, Any?>
        assertEquals(0, (state["ls"] as Number).toInt(), "Expected localStorage to remain empty")
        assertEquals(0, (state["ss"] as Number).toInt(), "Expected sessionStorage to remain empty")
        assertEquals("", state["cookie"] as String, "Expected document.cookie to remain empty")
    }

    fun open(waitUntil: LoadState = LoadState.NETWORKIDLE) {
        navigateTo(baseUrl, waitUntil)
    }

    fun openRoot(waitUntil: LoadState = LoadState.NETWORKIDLE) {
        navigateTo(server.rootUrl, waitUntil)
    }

    fun openSubpath(waitUntil: LoadState = LoadState.NETWORKIDLE) {
        navigateTo(server.subpathUrl, waitUntil)
    }

    private fun navigateTo(url: String, waitUntil: LoadState) {
        val response = page.navigate(url)
        assertTrue(response != null && response.ok()) {
            "Expected 2xx navigation response for $url, got ${response?.status()}"
        }
        page.waitForLoadState(waitUntil)
        page.locator("#pasteArea").waitFor(
            com.microsoft.playwright.Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE)
        )
    }

    fun pasteAndRead(text: String, waitForRendered: Boolean = true) {
        page.locator("#pasteArea").fill(text)
        page.locator("#readBtn").click()
        if (waitForRendered) {
            waitForReaderRendered()
        }
    }

    fun openAndRead(text: String) {
        open()
        pasteAndRead(text)
    }

    fun goBackToInput() {
        page.locator("#backBtn").click()
        page.waitForFunction(
            """() => {
                const iv = document.getElementById('inputView');
                const rv = document.getElementById('readerView');
                return iv && !iv.classList.contains('hidden') && rv && !rv.classList.contains('active');
            }"""
        )
    }

    fun goBack() = goBackToInput()

    fun waitForReaderRendered(timeoutMs: Double = 10_000.0) {
        page.waitForFunction(
            """() => {
                const rv = document.getElementById('readerView');
                const loader = document.getElementById('loader');
                const content = document.getElementById('readerContent');
                return Boolean(
                    rv && rv.classList.contains('active') &&
                    (!loader || !loader.classList.contains('active')) &&
                    content && content.innerHTML.trim().length > 0
                );
            }""",
            null,
            Page.WaitForFunctionOptions().setTimeout(timeoutMs)
        )
    }

    fun waitForText(selector: String, expectedSubstring: String, timeoutMs: Double = 10_000.0) {
        page.waitForFunction(
            """([sel, expected]) => {
                const el = document.querySelector(sel);
                return Boolean(el && (el.textContent || '').includes(expected));
            }""",
            listOf(selector, expectedSubstring),
            Page.WaitForFunctionOptions().setTimeout(timeoutMs)
        )
    }

    fun isMobileViewport(): Boolean {
        return page.evaluate("() => window.innerWidth <= 640") as Boolean
    }

    fun openMobileSheet() {
        val isExpanded = page.evaluate(
            "() => document.getElementById('toolbar')?.classList.contains('expanded') === true"
        ) as Boolean
        if (!isExpanded) {
            page.locator("#mobileFab").click()
            page.waitForFunction(
                "() => document.getElementById('toolbar')?.classList.contains('expanded') === true"
            )
        }
    }

    fun closeMobileSheet() {
        val isExpanded = page.evaluate(
            "() => document.getElementById('toolbar')?.classList.contains('expanded') === true"
        ) as Boolean
        if (isExpanded) {
            page.locator("#mobileFab").click()
            page.waitForFunction(
                "() => document.getElementById('toolbar')?.classList.contains('expanded') === false"
            )
        }
    }

    fun revealToolbar() {
        if (isMobileViewport()) {
            openMobileSheet()
            return
        }
        val hidden = page.evaluate(
            "() => document.getElementById('toolbar')?.classList.contains('hidden-bar') === true"
        ) as Boolean
        if (hidden) {
            page.mouse().move(300.0, 10.0)
            page.waitForFunction(
                "() => document.getElementById('toolbar')?.classList.contains('hidden-bar') === false"
            )
        }
    }

    fun expandAccordionSection(section: String) {
        revealToolbar()
        val isOpen = page.evaluate(
            """(sec) => {
                const el = document.querySelector('[data-settings-section="' + sec + '"]');
                return Boolean(el && el.classList.contains('is-open'));
            }""",
            section
        ) as Boolean
        if (!isOpen) {
            page.locator("[data-settings-section=\"$section\"] .settings-section-toggle").click()
            page.waitForFunction(
                """(sec) => {
                    const el = document.querySelector('[data-settings-section="' + sec + '"]');
                    return Boolean(el && el.classList.contains('is-open'));
                }""",
                section
            )
        }
    }

    fun expandSettingsSection(sectionName: String) = expandAccordionSection(sectionName)

    fun selectMode(dark: Boolean) {
        expandAccordionSection("theme")
        val targetId = if (dark) "#modeDark" else "#modeLight"
        page.locator(targetId).click()
        page.waitForFunction(
            """(sel) => document.querySelector(sel)?.getAttribute('aria-pressed') === 'true'""",
            targetId
        )
    }

    fun selectPresetByName(name: String) {
        val inDark = TestFixtures.DARK_PRESETS.any { it.name == name }
        val inLight = TestFixtures.LIGHT_PRESETS.any { it.name == name }
        if (inDark && !inLight) {
            selectMode(dark = true)
        } else if (inLight && !inDark) {
            selectMode(dark = false)
        } else {
            expandAccordionSection("theme")
        }

        val card = page.locator("#presetTrack .preset-card").filter(
            com.microsoft.playwright.Locator.FilterOptions().setHasText(name)
        ).first()
        card.click()
        waitForText("#themeSettingsSummary", name)
    }

    fun waitForServiceWorkerReady(timeoutMs: Double = 10_000.0): Boolean {
        return page.evaluate(
            """(timeout) => new Promise((resolve) => {
                if (!('serviceWorker' in navigator)) {
                    resolve(false);
                    return;
                }
                const timer = setTimeout(() => resolve(false), timeout);
                navigator.serviceWorker.ready
                    .then((reg) => {
                        clearTimeout(timer);
                        resolve(Boolean(reg && reg.active));
                    })
                    .catch(() => {
                        clearTimeout(timer);
                        resolve(false);
                    });
            })""",
            timeoutMs
        ) as Boolean
    }

    @Suppress("UNCHECKED_CAST")
    fun ttsMockLog(): List<Map<String, Any?>> {
        return page.evaluate("() => (window.__ttsMockLog || []).slice()") as List<Map<String, Any?>>
    }

    fun ttsFireBoundary(charIndex: Int, name: String = "word") {
        page.evaluate(
            "([idx, n]) => window.__ttsMock && window.__ttsMock.fireBoundary(idx, n)",
            listOf(charIndex, name)
        )
    }

    fun ttsFireEnd() {
        page.evaluate("() => window.__ttsMock && window.__ttsMock.fireEnd()")
    }

    fun ttsFireError(errorCode: String) {
        page.evaluate("(code) => window.__ttsMock && window.__ttsMock.fireError(code)", errorCode)
    }

    fun ttsSetVoices(voices: List<Map<String, Any>>) {
        page.evaluate("(list) => window.__ttsMock && window.__ttsMock.setVoices(list)", voices)
    }

    override fun close() {
        context.close()
    }
}
