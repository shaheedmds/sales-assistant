pluginManagement {
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Only used for artifacts pre-fetched into ~/.m2 when the build network is flaky
        // (see docs/DEVELOPMENT_STATUS.md). Restricted to artifacts that actually exist there.
        mavenLocal { content { includeGroupByRegex(".*") } }
        google()
        mavenCentral()
    }
}
rootProject.name = "SalesAssistant"
include(":app")
