// Google's copy of Maven Central comes first, because Maven Central itself often refuses GitHub's machines (error 429).
pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "the-lab"

include(":app")
include(":claude")
include(":core")
include(":core-testing")
include(":exercise-player")
include(":feature:food")
include(":feature:weight")
include(":feature:workouts")
include(":feature:habits")
