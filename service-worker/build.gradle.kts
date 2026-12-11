import java.security.MessageDigest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val generateSwCacheVersion = tasks.register("generateSwCacheVersion") {
    group = "build"
    description = "Generates deterministic SHA-256 cache version from web-app sources and resources"

    val webAppProjectDir = rootProject.projectDir.resolve("web-app")
    val inputDirs = listOf(
        webAppProjectDir.resolve("src/commonMain"),
        webAppProjectDir.resolve("src/jsMain"),
        webAppProjectDir.resolve("webpack.config.d")
    )
    val inputFiles = listOf(
        webAppProjectDir.resolve("build.gradle.kts"),
        rootProject.projectDir.resolve("gradle/libs.versions.toml")
    )
    val outputDir = layout.buildDirectory.dir("generated/swVersion")

    inputDirs.filter { it.exists() }.forEach { dir ->
        inputs.dir(dir).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputFiles.filter { it.exists() }.forEach { file ->
        inputs.file(file).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    outputs.dir(outputDir)

    doLast {
        val digest = MessageDigest.getInstance("SHA-256")
        val allFiles = mutableListOf<Pair<String, java.io.File>>()
        for (dir in inputDirs) {
            if (!dir.exists()) continue
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = file.relativeTo(rootProject.projectDir).invariantSeparatorsPath
                allFiles.add(rel to file)
            }
        }
        for (file in inputFiles) {
            if (file.isFile) {
                val rel = file.relativeTo(rootProject.projectDir).invariantSeparatorsPath
                allFiles.add(rel to file)
            }
        }
        allFiles.sortBy { it.first }
        for ((relPath, file) in allFiles) {
            digest.update(relPath.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(file.readBytes())
            digest.update(0)
        }
        val hashHex = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
        val targetFile = outputDir.get().asFile.resolve("io/reader/sw/GeneratedSwVersion.kt")
        targetFile.parentFile.mkdirs()
        targetFile.writeText(
            """
            package io.reader.sw

            internal const val GENERATED_SW_CACHE_VERSION: String = "$hashHex"
            """.trimIndent() + "\n"
        )
    }
}

kotlin {
    jvmToolchain(21)

    jvm {
        testRuns.named("test") {
            executionTask.configure {
                useJUnitPlatform()
            }
        }
    }

    js {
        browser {
            commonWebpackConfig {
                outputFileName = "sw.js"
                devtool = null
            }
            testTask {
                val chromeBin = listOf(
                    System.getenv("CHROME_BIN"),
                    System.getenv("CHROME_EXECUTABLE"),
                    "/usr/bin/google-chrome"
                ).firstOrNull { !it.isNullOrBlank() && file(it.trim()).isFile }?.trim()
                if (chromeBin != null) {
                    environment("CHROME_BIN", chromeBin)
                }
                useKarma {
                    useChromeHeadlessNoSandbox()
                }
            }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateSwCacheVersion.map { it.outputs.files.singleFile })
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(libs.junit.jupiter)
            runtimeOnly(libs.junit.platform.launcher)
        }
    }
}
