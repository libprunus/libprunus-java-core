pluginManagement {
    includeBuild("build-logic")
}

plugins {
    id("com.autonomousapps.build-health") version "3.19.1"
}

dependencyResolutionManagement {
    // Single source of truth for repositories: FAIL_ON_PROJECT_REPOS rejects any
    // declared in a project or convention plugin.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenLocal()
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "libprunus-java-core"

include("libprunus-bom")
include("libprunus-core")
include("libprunus-core-plugin")
include("libprunus-flyway")
include("libprunus-spring")
