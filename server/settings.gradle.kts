// The YahdSell server is its own Gradle build so it can be deployed on its own
// (see Dockerfile). It shares the JSON models and API client with the app.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "yahdsell-server"

include(":shared")
project(":shared").projectDir = file("../shared")
