@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        // Dagger and Hilt live on Maven Central only; skipping Google's repository for them
        // avoids a failed lookup there stopping the build.
        google { content { excludeGroupByRegex("com\\.google\\.dagger.*") } }
        mavenCentral()
        // Google's copy of Maven Central, used when Maven Central itself doesn't answer.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { excludeGroupByRegex("com\\.google\\.dagger.*") } }
        mavenCentral()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "yahdsell"
include(":app")
// Models and API client shared with the server (see server/).
include(":shared")
