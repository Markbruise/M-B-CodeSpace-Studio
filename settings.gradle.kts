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

rootProject.name = "M-B-CodeSpace-Studio"

include(
    ":app",
    ":core:model",
    ":core:settings",
    ":core:designsystem",
    ":feature:settings",
)
