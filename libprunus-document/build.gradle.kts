import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
    id("org.libprunus.performance-test")
}

dependencies {
    implementation(project(":libprunus-crypto"))
    implementation(project(":libprunus-crypto-zip"))
    api(project(":libprunus-file"))
    api(project(":libprunus-document-rendering"))
    api(project(":libprunus-json"))
    implementation(libs.mime4j.core)
    implementation(libs.pdfbox)
    implementation(libs.poi.scratchpad)
    // poi-ooxml-lite lacks the style and numbering schema classes; poi-ooxml-full replaces it, never both.
    implementation(libs.poi.ooxml) {
        exclude(group = "org.apache.poi", module = "poi-ooxml-lite")
    }
    implementation(libs.poi.ooxml.full)
    implementation(libs.commons.compress)
    implementation(libs.commons.io)

    implementation(libs.autolink)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.commonmark.ext.footnotes)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.task.list.items)

    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(gradleTestKit())
    testImplementation(libs.groovy.json)
    testImplementation(libs.logback.classic)
    testImplementation(libs.zip4j)
    testImplementation("org.commonmark:commonmark-test-util:${libs.versions.commonmark.get()}") {
        isTransitive = false
    }
}

testing.suites.named<JvmTestSuite>("performanceTest") {
    dependencies {
        implementation(project(":libprunus-dependency-test"))
        // The archive measurement spec uses ArchiveJvm from src/test.
        implementation(files(sourceSets.test.get().output))
    }
}

val documentRepository = org.libprunus.buildlogic.ConsumerRepository.stage(project, listOf(":libprunus-document"))
pitest {
    // The external process resolves published jars outside the mutation class loader.
    excludedTestClasses.add("org.libprunus.document.DocumentPublicationIntegrationSpec")
}
sourceSets.test {
    java.srcDirs("src/test/consumer/src/format/java", "src/test/consumer/src/rendering/java")
}
tasks.test {
    inputs.files(documentRepository).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/test/consumer").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("candidateRepository", layout.buildDirectory.dir("consumer-repository").get().asFile.toURI())
    systemProperty("candidateVersion", project.version.toString())
    systemProperty("commonmarkVersion", libs.versions.commonmark.get())
    systemProperty("poiVersion", libs.versions.poi.get())
    systemProperty("mime4jVersion", libs.versions.mime4j.get())
}

// Mime4j derives its automatic module name from the published filename.
fun Task.trackModulePath(dependencies: FileCollection) {
    inputs.files(dependencies).withNormalizer(ClasspathNormalizer::class.java)
    inputs.property("moduleFilenames", dependencies.elements.map { paths -> paths.map { it.asFile.name } })
}

tasks.compileJava {
    val dependencies = classpath
    modularity.inferModulePath.set(false)
    trackModulePath(dependencies)
    options.compilerArgumentProviders.add(CommandLineArgumentProvider {
        listOf("--module-path", dependencies.asPath)
    })
    classpath = files()
}

tasks.javadoc {
    val dependencies = sourceSets.main.get().compileClasspath
    modularity.inferModulePath.set(false)
    trackModulePath(dependencies)
    classpath = files()
    doFirst {
        (this as Javadoc).options.modulePath(dependencies.files.toList())
    }
}
