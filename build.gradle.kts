import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.Sync
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnLockMismatchReport
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootEnvSpec

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ktlint) apply false
}

// Ensure Google's Maven Central mirror is always registered on every subproject,
// even if a plugin adds a project-level repo under RepositoriesMode.PREFER_PROJECT.
subprojects {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

// Configure preinstalled Node.js across root AND every JS subproject.
// (Each subproject's NodeJsEnvSpec defaults its `download` convention from NodeJsRootExtension, not root's NodeJsEnvSpec.)
allprojects {
    plugins.withType<NodeJsPlugin> {
        extensions.configure<NodeJsEnvSpec> {
            download.set(false)
        }
    }
}

// Configure preinstalled Yarn on the root project (YarnPlugin is root-only).
plugins.withType<YarnPlugin> {
    extensions.configure<YarnRootEnvSpec> {
        download.set(false)
        yarnLockMismatchReport.set(YarnLockMismatchReport.WARNING)
        yarnLockAutoReplace.set(true)
    }
}

// Ensure subprojects have registered jsBrowserDistribution before wiring assembleDist.
evaluationDependsOn(":web-app")
evaluationDependsOn(":service-worker")

tasks.register<Sync>("assembleDist") {
    group = "distribution"
    description = "Assembles the production PWA distribution into build/dist/pwa/"

    from(project(":web-app").tasks.named("jsBrowserDistribution")) {
        exclude("**/*.map", "**/*.LICENSE.txt")
    }
    from(project(":service-worker").tasks.named("jsBrowserDistribution")) {
        include("sw.js")
    }
    into(layout.buildDirectory.dir("dist/pwa"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
}
