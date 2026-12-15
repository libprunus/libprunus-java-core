plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    implementation(libs.archunit)
    implementation(project(":libprunus-json"))
}

tasks.withType<JacocoCoverageVerification>().configureEach { violationRules.isFailOnViolation = false }
