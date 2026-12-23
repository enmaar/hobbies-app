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
        // Local-only screen captures (hobbies.shots, never in CI): Maven Central's Google mirror for Robolectric's big jars.
        if (providers.gradleProperty("hobbies.shots").orNull == "true") maven("https://maven-central.storage-download.googleapis.com/maven2/")
        google()
        mavenCentral()
    }
}
rootProject.name = "HobbyTracker"
include(":app")
