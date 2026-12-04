import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.io.File

plugins {
    alias(libs.plugins.kotlin.jvm)
}

repositories {
    // CRITICAL: Never call mavenCentral() — repo1.maven.org returns HTTP 429 in this environment.
    maven("https://maven-central.storage-download.googleapis.com/maven2/")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.playwright)
}

tasks.test {
    mustRunAfter(":assembleDist")
    outputs.upToDateWhen { false }
    maxParallelForks = 1
    maxHeapSize = "1024m"

    useJUnitPlatform {
        System.getProperty("includeTags")
            ?.split(",")
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.takeIf(List<String>::isNotEmpty)
            ?.let { includeTags(*it.toTypedArray()) }

        System.getProperty("excludeTags")
            ?.split(",")
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.takeIf(List<String>::isNotEmpty)
            ?.let { excludeTags(*it.toTypedArray()) }
    }

    val defaultDistDir = rootProject.layout.buildDirectory.dir("dist/pwa").get().asFile
    val rawDistDir = System.getProperty("distDir")?.trim().orEmpty()
    val resolvedDistDir = when {
        rawDistDir.isEmpty() -> defaultDistDir
        File(rawDistDir).isAbsolute -> File(rawDistDir)
        else -> {
            val fromRoot = rootProject.file(rawDistDir)
            val fromProject = project.file(rawDistDir)
            when {
                fromRoot.exists() -> fromRoot
                fromProject.exists() -> fromProject
                rawDistDir.startsWith("..") -> fromProject
                else -> fromRoot
            }
        }
    }.normalize().absolutePath
    systemProperty("distDir", resolvedDistDir)

    listOf("headless", "browserExe", "slowMo").forEach { prop ->
        System.getProperty(prop)?.let { systemProperty(prop, it) }
    }

    val preinstalledBrowsers = file("/opt/ms-playwright")
    val hasExplicitBrowser = !System.getProperty("browserExe").isNullOrBlank() ||
        listOf(
            "BROWSER_EXE",
            "PLAYWRIGHT_CHROMIUM_EXECUTABLE",
            "CHROMIUM_EXECUTABLE",
            "CHROME_EXECUTABLE"
        ).any { !System.getenv(it).isNullOrBlank() } ||
        file("/usr/bin/google-chrome").isFile

    if (System.getenv("PLAYWRIGHT_BROWSERS_PATH").isNullOrBlank() && preinstalledBrowsers.isDirectory) {
        environment("PLAYWRIGHT_BROWSERS_PATH", preinstalledBrowsers.absolutePath)
    }
    if (System.getenv("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD").isNullOrBlank() &&
        (preinstalledBrowsers.isDirectory || hasExplicitBrowser)
    ) {
        environment("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")
    }

    listOf(
        "BROWSER_EXE",
        "PLAYWRIGHT_CHROMIUM_EXECUTABLE",
        "CHROMIUM_EXECUTABLE",
        "CHROME_EXECUTABLE"
    ).forEach { envKey ->
        System.getenv(envKey)?.takeIf(String::isNotBlank)?.let { environment(envKey, it) }
    }

    testLogging {
        events(
            TestLogEvent.PASSED,
            TestLogEvent.SKIPPED,
            TestLogEvent.FAILED,
            TestLogEvent.STANDARD_ERROR
        )
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}
