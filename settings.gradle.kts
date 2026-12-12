@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        // Dagger and Hilt live on Maven Central only; skipping Google's repository for them
        // avoids a failed lookup there stopping the build.
        google { content { excludeGroupByRegex("com\\.google\\.dagger.*") } }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { excludeGroupByRegex("com\\.google\\.dagger.*") } }
        mavenCentral()
    }
}

rootProject.name = "yahdsell"
include(":app")
// Models and API client shared with the server (see server/).
include(":shared")
