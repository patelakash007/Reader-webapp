pluginManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "Reader-webapp"

include(":web-app", ":service-worker")
if (file("e2e-tests/build.gradle.kts").exists()) {
    include(":e2e-tests")
}
