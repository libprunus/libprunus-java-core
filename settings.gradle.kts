pluginManagement {
    includeBuild("build-logic")
}

plugins {
    id("com.autonomousapps.build-health") version "3.20.4"
}

dependencyResolutionManagement {
    // Single source of truth for repositories: FAIL_ON_PROJECT_REPOS rejects any
    // declared in a project or convention plugin.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "libprunus-java-core"

include("libprunus-bom")
include("libprunus-core")
include("libprunus-core-plugin")
include("libprunus-crypto")
include("libprunus-crypto-zip")
include("libprunus-document")
include("libprunus-file")
include("libprunus-flyway")
include("libprunus-spring")
include("python-test-environment")
