pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor (YouTube connector) is only published through JitPack.
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "Pulse"
include(":app")
