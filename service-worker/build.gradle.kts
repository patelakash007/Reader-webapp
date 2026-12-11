import java.io.File
import java.security.MessageDigest
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

abstract class GenerateSwCacheVersionTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFiles: ConfigurableFileCollection

    @get:Internal
    abstract val rootDirPath: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val rootDir = File(rootDirPath.get())
        val digest = MessageDigest.getInstance("SHA-256")
        val allFiles = sourceFiles.files
            .filter { it.isFile }
            .map { file -> file.relativeTo(rootDir).invariantSeparatorsPath to file }
            .sortedBy { it.first }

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

val generateSwCacheVersion = tasks.register<GenerateSwCacheVersionTask>("generateSwCacheVersion") {
    group = "build"
    description = "Generates deterministic SHA-256 cache version from web-app sources, resources, and SW config"

    val webAppProjectDir = rootProject.projectDir.resolve("web-app")
    sourceFiles.from(
        fileTree(webAppProjectDir.resolve("src/commonMain")),
        fileTree(webAppProjectDir.resolve("src/jsMain")),
        fileTree(webAppProjectDir.resolve("webpack.config.d")),
        webAppProjectDir.resolve("build.gradle.kts"),
        rootProject.projectDir.resolve("gradle/libs.versions.toml"),
        layout.projectDirectory.file("src/commonMain/kotlin/io/reader/sw/ServiceWorkerConfig.kt")
    )
    rootDirPath.set(rootProject.projectDir.absolutePath)
    outputDir.set(layout.buildDirectory.dir("generated/swVersion"))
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
            kotlin.srcDir(generateSwCacheVersion.flatMap { it.outputDir })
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
