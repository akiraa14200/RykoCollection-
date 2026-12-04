pluginManagement {
    repositories {
        google()
        // Google-hosted Maven Central mirror reduces CI failures from Maven Central HTTP 429 responses.
        maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Prefer the mirror before Maven Central to avoid transient rate limits in GitHub Actions.
        maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        maven(url = "https://jitpack.io")
    }
}
rootProject.name = "RykoCollectionNative"
include(":app")
