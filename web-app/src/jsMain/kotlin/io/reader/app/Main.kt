package io.reader.app

import kotlinx.browser.document
import org.w3c.dom.HTMLElement

private fun isKarmaTestRunner(): Boolean {
    return js("typeof window !== 'undefined' && typeof window.__karma__ !== 'undefined'") as Boolean
}

private fun bootApplication() {
    try {
        // Only initialize when the app shell is mounted in the document.
        if (document.getElementById("app") == null) return
        App.init(document)
    } catch (error: Throwable) {
        console.error("Reader application failed to initialize.", error)
        val status = document.getElementById("statusMessage") as? HTMLElement
        if (status != null) {
            status.textContent = "Reader could not load. Please reload the page."
            status.className = "status-message show error"
        }
    }
}

fun main() {
    if (isKarmaTestRunner()) return
    val readyState = (document.asDynamic().readyState as? String).orEmpty()
    if (readyState == "loading") {
        document.addEventListener("DOMContentLoaded", { bootApplication() })
    } else {
        bootApplication()
    }
}
