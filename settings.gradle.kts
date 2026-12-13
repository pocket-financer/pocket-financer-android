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
    }
}

rootProject.name = "PocketFinancer"

include(":app")
include(":inference")
include(":data")
include(":sms")
include(":notifications")
include(":hardware")
include(":pipeline")
