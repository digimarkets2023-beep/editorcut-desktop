rootProject.name = "EditorCutDesktop"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        // Google's repository is only used for AndroidX libraries that Compose depends on.
        google {
            content {
                includeGroupByRegex("androidx\\..*")
            }
        }
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":app")
include(":core:designsystem")
include(":core:media")
include(":core:photo")
include(":core:ai")
include(":core:video")
include(":core:documents")
