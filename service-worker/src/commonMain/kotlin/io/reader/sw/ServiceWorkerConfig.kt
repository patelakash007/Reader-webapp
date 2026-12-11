package io.reader.sw

object ServiceWorkerConfig {
    const val CACHE_PREFIX: String = "reader-webapp-"
    const val CACHE_NAME: String = "${CACHE_PREFIX}shell-$GENERATED_SW_CACHE_VERSION"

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
