plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
    id("org.libprunus.performance-test")
}

dependencies {
    api(libs.slf4j.api)
    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.logback.classic)
}

val bytesFixtureSources = objects.sourceDirectorySet("bytesFixture", "Shared bytes fixture")
bytesFixtureSources.srcDir(layout.projectDirectory.dir("src/test/groovy"))
bytesFixtureSources.include("org/libprunus/core/bytes/fixture/BytesFixture.groovy")
sourceSets.named("performanceTest") {
    extensions.getByType(org.gradle.api.tasks.GroovySourceDirectorySet::class.java)
        .source(bytesFixtureSources)
}

testing.suites.named<JvmTestSuite>("performanceTest") {
    dependencies {
        implementation(project(":libprunus-dependency-test"))
    }
}
