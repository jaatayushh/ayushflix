pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "My Application"
include(":app")
include(":baselineprofile")
val localProps = java.util.Properties().apply {
    val f = File(rootDir, "local.properties")
    if (f.exists()) load(f.inputStream())
}
val useLocalFfmpeg = listOf(
    startParameter.projectProperties["useLocalFfmpegDecoder"],
    System.getenv("USE_LOCAL_FFMPEG_DECODER"),
    localProps.getProperty("USE_LOCAL_FFMPEG_DECODER")
).any { it?.trim()?.lowercase() in setOf("1", "true", "yes", "on") }
if (useLocalFfmpeg) {
    include(":ffmpeg-decoder-downmix")
}
