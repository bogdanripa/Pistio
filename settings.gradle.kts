rootProject.name = "Pistio"

pluginManagement {
    repositories {
        google()
        // Google's mirror of Maven Central first (Central itself often rate-limits CI machines).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

include(":shared")
include(":androidApp")
include(":wearApp")
