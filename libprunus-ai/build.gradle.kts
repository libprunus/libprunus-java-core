plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
    id("java-test-fixtures")
    id("org.libprunus.performance-test")
}

publishedTestFixtures { enabled = true }

dependencies {
    api(project(":libprunus-core"))
    api(project(":libprunus-json"))
    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.logback.classic)
    testRuntimeOnly(project(":libprunus-ai-http"))
}

testing.suites.named<JvmTestSuite>("performanceTest") {
    dependencies {
        implementation(project(":libprunus-dependency-test"))
        // The observation measurement drives the client through StandaloneCalls from src/test.
        implementation(files(sourceSets.test.get().output))
        implementation(testFixtures(project()))
        implementation(libs.logback.classic)
        runtimeOnly(project(":libprunus-ai-http"))
    }
}

tasks.processResources {
    val artifactVersion = project.version.toString()
    inputs.property("artifactVersion", artifactVersion)
    filesMatching("org/libprunus/ai/client/artifact.properties") {
        expand("artifactVersion" to artifactVersion)
    }
}
