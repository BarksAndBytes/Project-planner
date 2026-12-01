rootProject.name = "work-dashboard"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

// Leash (device pairing and sync) is a git submodule, built from source.
includeBuild("leash")

include(":shared", ":sync", ":androidApp", ":desktopApp")
