package io.reader.sw

object ServiceWorkerConfig {
    const val CACHE_PREFIX: String = "reader-webapp-"
    const val CACHE_NAME: String = "reader-webapp-shell-v23"

    val APP_SHELL: List<String> = listOf(
        "./",
        "./index.html",
        "./style.css",
        "./reader-webapp.js",
        "./manifest.webmanifest",
        "./icons/icon-192.png",
        "./icons/icon-512.png",
        "./icons/maskable-192.png",
        "./icons/maskable-512.png"
    )
}
