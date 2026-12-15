import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification

plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-ai"))
    runtimeOnly(project(":libprunus-ai-http"))
}

tasks.withType<JacocoCoverageVerification>().configureEach { violationRules.isFailOnViolation = false }
