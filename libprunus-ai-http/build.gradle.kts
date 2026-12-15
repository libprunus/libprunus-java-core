import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoReportBase

plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.performance-test")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-ai"))
    implementation(project(":libprunus-core"))
    implementation(platform(libs.spring.boot.bom))
    implementation(libs.httpclient5)
    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.logback.classic)
    testImplementation(testFixtures(project(":libprunus-ai")))
}

testing.suites.named<JvmTestSuite>("performanceTest") {
    dependencies {
        implementation(project(":libprunus-dependency-test"))
    }
}

tasks.processResources {
    val artifactName = project.name
    val artifactVersion = project.version.toString()
    inputs.property("artifactName", artifactName)
    inputs.property("artifactVersion", artifactVersion)
    filesMatching("org/libprunus/ai/http/artifact.properties") {
        expand("artifactName" to artifactName, "artifactVersion" to artifactVersion)
    }
}

val handoffSpecs = listOf(
    "org.libprunus.ai.http.RequestHandoffIntegrationSpec",
    "org.libprunus.ai.http.HttpResponsePermitIdleIntegrationSpec",
)

fun Test.selectHandoffCases() {
    val tests = sourceSets.test.get()
    testClassesDirs = tests.output.classesDirs
    classpath = tests.runtimeClasspath
    filter {
        handoffSpecs.forEach { includeTestsMatching(it) }
        isFailOnNoMatchingTests = true
    }
}

val collectHandoffTests = tasks.register<Test>("collectHandoffTests") {
    selectHandoffCases()
    dryRun.set(true)
}

val focusedHandoffTest = tasks.register<Test>("focusedHandoffTest") {
    mustRunAfter(collectHandoffTests)
    selectHandoffCases()
}

tasks.check { dependsOn(focusedHandoffTest) }

val ordinaryTest = tasks.test
ordinaryTest.configure { mustRunAfter(focusedHandoffTest) }

val includeFocusedCoverage = objects.property(Boolean::class.java).convention(true)

fun Test.hasNoCommandLineSelection(): Boolean =
    (inputs.properties["filter.commandLineIncludePatterns"] as? Set<*>)?.isEmpty() == true

gradle.taskGraph.whenReady {
    val ordinarySelected = hasTask(ordinaryTest.get())
    val focusedSelected = ordinarySelected && hasTask(focusedHandoffTest.get())
    includeFocusedCoverage.set(!ordinarySelected || focusedSelected)
    if (ordinarySelected && focusedSelected) {
        val ordinary = ordinaryTest.get()
        val focused = focusedHandoffTest.get()
        if (!ordinary.dryRun.get() && !focused.dryRun.get() &&
            ordinary.filter.includePatterns.isEmpty() &&
            focused.filter.includePatterns == handoffSpecs.toSet() &&
            ordinary.hasNoCommandLineSelection() && focused.hasNoCommandLineSelection()
        ) {
            ordinary.filter { handoffSpecs.forEach { excludeTestsMatching(it) } }
        }
    }
}

tasks.withType<JacocoReportBase>().configureEach {
    mustRunAfter(focusedHandoffTest)
    val includeCoverage = includeFocusedCoverage
    val destination = checkNotNull(focusedHandoffTest.get().extensions.getByType<JacocoTaskExtension>().destinationFile)
    executionData.from(files(destination).filter { includeCoverage.get() && it.exists() })
}
