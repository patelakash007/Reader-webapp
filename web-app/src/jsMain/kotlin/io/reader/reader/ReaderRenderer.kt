package io.reader.reader

import io.reader.core.CoreUtils
import io.reader.dom.BrowserAppContext
import io.reader.markdown.MarkdownParser
import io.reader.tts.TtsControllerApi
import io.reader.ui.UiController
import kotlinx.browser.window
import kotlin.js.Date

class ReaderRenderer(
    private val ctx: BrowserAppContext,
    private val ui: UiController,
    private val tts: TtsControllerApi
) {
    companion object {
        private const val STREAM_THRESHOLD = 30_000
        private const val CHUNK_WRAP_THRESHOLD = 10_000
        private const val FIRST_CHUNK_CHARS = 6_000
        private const val STREAM_CHUNK_CHARS = 18_000
        private const val FRAME_BUDGET_MS = 10.0
    }

    private fun scheduleSoon(fn: () -> Unit) {
        val hasQueueMicrotask = js("typeof queueMicrotask === 'function'") as Boolean
        if (hasQueueMicrotask) {
            js("queueMicrotask")(fn)
        } else {
            window.setTimeout(fn, 0)
        }
    }

    private fun scheduleNextFrame(fn: () -> Unit) {
        window.requestAnimationFrame { fn() }
    }

    private fun scheduleAfterPaint(fn: () -> Unit) {
        window.requestAnimationFrame { window.setTimeout(fn, 0) }
    }

    private fun nowMs(): Double {
        return try {
            window.performance.now()
        } catch (_: Throwable) {
            Date.now()
        }
    }

    fun renderTextAsync(text: String, onComplete: () -> Unit, suppressLoader: Boolean = false) {
        val contentEl = ctx.els.readerContent ?: return
        val renderId = ctx.state.reader.cancelPendingRender()
        tts.invalidateTokenization()

        var loaderVisible = false
        fun showLoaderIfAllowed() {
            if (suppressLoader || loaderVisible) return
            loaderVisible = true
            ui.showLoader("Preparing reader...")
        }
        fun hideLoaderIfShown() {
            if (!loaderVisible) return
            loaderVisible = false
            ui.hideLoader()
        }

        contentEl.textContent = ""

        fun startRender() {
            if (renderId != ctx.state.reader.activeRenderId) return
            val stream = try {
                MarkdownParser.createChunkedMarkdownStream(
                    markdown = text,
                    targetChars = STREAM_CHUNK_CHARS,
                    firstChunkChars = FIRST_CHUNK_CHARS,
                    smartHeadings = true
                )
            } catch (err: Throwable) {
                if (renderId != ctx.state.reader.activeRenderId) return
                hideLoaderIfShown()
                ui.showStatus("Could not render this text safely: ${CoreUtils.formatError(err)}", "error")
                return
            }

            lateinit var flushRemaining: () -> Unit
            flushRemaining = {
                if (renderId != ctx.state.reader.activeRenderId || stream.isDone) {
                    if (ctx.state.reader.flushRender === flushRemaining) {
                        ctx.state.reader.flushRender = null
                    }
                } else {
                    try {
                        val batch = StringBuilder()
                        while (!stream.isDone) {
                            val chunk = stream.nextChunk(STREAM_CHUNK_CHARS) ?: break
                            if (chunk.html.isNotEmpty()) {
                                batch.append("<div class=\"reader-chunk\">").append(chunk.html).append("</div>")
                            }
                        }
                        if (batch.isNotEmpty() && renderId == ctx.state.reader.activeRenderId) {
                            contentEl.insertAdjacentHTML("beforeend", batch.toString())
                        }
                    } catch (err: Throwable) {
                        if (renderId == ctx.state.reader.activeRenderId) {
                            ui.showStatus("Could not render this text safely: ${CoreUtils.formatError(err)}", "error")
                        }
                    } finally {
                        if (ctx.state.reader.flushRender === flushRemaining) {
                            ctx.state.reader.flushRender = null
                        }
                    }
                }
            }

            lateinit var pumpRemaining: () -> Unit
            pumpRemaining = {
                if (renderId == ctx.state.reader.activeRenderId) {
                    if (stream.isDone) {
                        if (ctx.state.reader.flushRender === flushRemaining) {
                            ctx.state.reader.flushRender = null
                        }
                    } else {
                        try {
                            val deadline = nowMs() + FRAME_BUDGET_MS
                            val batch = StringBuilder()
                            var chunksInFrame = 0
                            while (!stream.isDone && (chunksInFrame == 0 || nowMs() < deadline)) {
                                val chunk = stream.nextChunk(STREAM_CHUNK_CHARS) ?: break
                                if (chunk.html.isNotEmpty()) {
                                    batch.append("<div class=\"reader-chunk\">").append(chunk.html).append("</div>")
                                    chunksInFrame += 1
                                }
                            }
                            if (renderId == ctx.state.reader.activeRenderId) {
                                if (batch.isNotEmpty()) {
                                    contentEl.insertAdjacentHTML("beforeend", batch.toString())
                                    tts.onChunkRendered()
                                }
                                if (!stream.isDone) {
                                    scheduleNextFrame(pumpRemaining)
                                } else if (ctx.state.reader.flushRender === flushRemaining) {
                                    ctx.state.reader.flushRender = null
                                }
                            }
                        } catch (err: Throwable) {
                            if (renderId == ctx.state.reader.activeRenderId) {
                                if (ctx.state.reader.flushRender === flushRemaining) {
                                    ctx.state.reader.flushRender = null
                                }
                                ui.showStatus("Could not render this text safely: ${CoreUtils.formatError(err)}", "error")
                            }
                        }
                    }
                }
            }

            try {
                if (stream.usesFallback) {
                    fun runFallbackRender() {
                        if (renderId != ctx.state.reader.activeRenderId) return
                        try {
                            val fullHtml = stream.nextChunk(text.length)?.html.orEmpty()
                            if (renderId != ctx.state.reader.activeRenderId) return
                            if (fullHtml.isNotEmpty()) {
                                contentEl.insertAdjacentHTML("beforeend", fullHtml)
                            }
                            hideLoaderIfShown()
                            if (renderId == ctx.state.reader.activeRenderId) onComplete()
                        } catch (err: Throwable) {
                            if (renderId != ctx.state.reader.activeRenderId) return
                            hideLoaderIfShown()
                            ui.showStatus("Could not render this text safely: ${CoreUtils.formatError(err)}", "error")
                        }
                    }
                    if (text.length > STREAM_THRESHOLD) {
                        showLoaderIfAllowed()
                        scheduleAfterPaint(::runFallbackRender)
                    } else {
                        runFallbackRender()
                    }
                    return
                }

                if (text.length <= STREAM_THRESHOLD) {
                    val html = if (text.length > CHUNK_WRAP_THRESHOLD) {
                        val sb = StringBuilder()
                        val firstPart = stream.nextChunk(FIRST_CHUNK_CHARS)?.html.orEmpty()
                        if (firstPart.isNotEmpty()) {
                            sb.append("<div class=\"reader-chunk\">").append(firstPart).append("</div>")
                        }
                        while (!stream.isDone) {
                            val part = stream.nextChunk(STREAM_CHUNK_CHARS)?.html.orEmpty()
                            if (part.isNotEmpty()) {
                                sb.append("<div class=\"reader-chunk\">").append(part).append("</div>")
                            }
                        }
                        sb.toString()
                    } else {
                        stream.nextChunk(text.length + 1)?.html.orEmpty()
                    }
                    if (renderId != ctx.state.reader.activeRenderId) return
                    if (html.isNotEmpty()) {
                        contentEl.insertAdjacentHTML("beforeend", html)
                    }
                    hideLoaderIfShown()
                    if (renderId == ctx.state.reader.activeRenderId) onComplete()
                    return
                }

                val firstChunk = stream.nextChunk(FIRST_CHUNK_CHARS)?.html.orEmpty()
                if (renderId != ctx.state.reader.activeRenderId) return
                if (firstChunk.isNotEmpty()) {
                    contentEl.insertAdjacentHTML("beforeend", "<div class=\"reader-chunk\">$firstChunk</div>")
                }
                hideLoaderIfShown()
                if (!stream.isDone) {
                    ctx.state.reader.flushRender = flushRemaining
                }
                if (renderId == ctx.state.reader.activeRenderId) onComplete()
                if (!stream.isDone && renderId == ctx.state.reader.activeRenderId) {
                    scheduleAfterPaint(pumpRemaining)
                }
            } catch (err: Throwable) {
                if (renderId != ctx.state.reader.activeRenderId) return
                ctx.state.reader.flushRender = null
                hideLoaderIfShown()
                ui.showStatus("Could not render this text safely: ${CoreUtils.formatError(err)}", "error")
            }
        }

        scheduleSoon(::startRender)
    }
}
