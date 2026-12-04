plugins {
    alias(libs.plugins.kotlin.multiplatform)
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
                outputFileName = "reader-webapp.js"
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
        commonMain.dependencies {
            implementation(libs.jetbrains.markdown)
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
