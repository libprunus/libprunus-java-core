plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
    id("org.libprunus.performance-test")
}

dependencies {
    api(project(":libprunus-core"))
    implementation(libs.jackson.core)
    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.logback.classic)
}

testing.suites.named<JvmTestSuite>("performanceTest") {
    dependencies {
        implementation(project(":libprunus-dependency-test"))
        // The measurement specs reuse JSON fixtures from src/test.
        implementation(files(sourceSets.test.get().output))
    }
}
