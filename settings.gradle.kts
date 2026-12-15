pluginManagement {
    includeBuild("build-logic")
}

plugins {
    id("org.libprunus.build-logic") apply false
    id("com.autonomousapps.build-health") version "3.21.0"
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            // The catalog lives in build-logic so both builds can read it within their own roots.
            from(files("build-logic/gradle/libs.versions.toml"))
        }
    }
    // Single source of truth for repositories: FAIL_ON_PROJECT_REPOS rejects any
    // declared in a project or convention plugin.
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "libprunus-java-core"

includeBuild("build-foundation")

includeBuild("build-logic") {
    dependencySubstitution {
        substitute(module("org.libprunus:build-logic")).using(project(":"))
    }
}

include("libprunus-ai")
include("libprunus-ai-anthropic")
include("libprunus-ai-http")
include("libprunus-ai-openai")
include("libprunus-bom")
include("libprunus-core")
include("libprunus-core-plugin")
include("libprunus-crypto")
include("libprunus-crypto-zip")
include("libprunus-dependency-test")
include("libprunus-document")
include("libprunus-document-rendering")
include("libprunus-file")
include("libprunus-flyway")
include("libprunus-json")
include("libprunus-spring")
include("python-test-environment")
