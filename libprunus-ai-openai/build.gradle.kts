import java.time.Duration
import org.gradle.api.tasks.WriteProperties
import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
    id("java-test-fixtures")
}

publishedTestFixtures { enabled = true }

dependencies {
    api(project(":libprunus-ai"))
    runtimeOnly(project(":libprunus-ai-http"))
    testFixturesApi(testFixtures(project(":libprunus-ai")))
    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(testFixtures(project(":libprunus-ai")))
    testImplementation(libs.groovy.json)
}

val responsesArtifact = tasks.register<WriteProperties>("responsesArtifact") {
    property("name", project.name)
    property("version", project.version.toString())
    destinationFile.set(layout.buildDirectory.file("generated/responses/artifact.properties"))
}

tasks.processResources {
    from(responsesArtifact) { into("org/libprunus/ai/openai/responses") }
}

val modulePathTest = sourceSets.create("modulePathTest")
configurations[modulePathTest.implementationConfigurationName].extendsFrom(configurations.api.get())
configurations[modulePathTest.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())
dependencies.add(modulePathTest.implementationConfigurationName, files(tasks.named<Jar>("jar").flatMap { it.archiveFile }))

tasks.named<JavaCompile>(modulePathTest.compileJavaTaskName) {
    source(fileTree("src/testFixtures/java") {
        include("org/libprunus/ai/openai/responses/fixture/ResponsesRegistration.java")
    })
}

val runModulePathTest = tasks.register<JavaExec>("runModulePathTest") {
    val consumerCompileClasspath = modulePathTest.compileClasspath
    classpath = modulePathTest.runtimeClasspath
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    mainModule.set("org.libprunus.ai.openai.consumer")
    mainClass.set("org.libprunus.ai.openai.consumer.ModularConsumer")
    jvmArgs("--add-modules", "org.apache.httpcomponents.client5.httpclient5")
    args(project.version.toString())
    inputs.files(consumerCompileClasspath)
        .withPropertyName("consumerCompileModulePath")
        .withPathSensitivity(PathSensitivity.NAME_ONLY)
    argumentProviders.add(CommandLineArgumentProvider { listOf(consumerCompileClasspath.asPath) })
    timeout.set(Duration.ofMinutes(1))
}
org.libprunus.buildlogic.PerformanceTestPlugin.registerPredecessor(project, runModulePathTest)
tasks.check { dependsOn(runModulePathTest) }
