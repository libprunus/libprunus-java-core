import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.plugin.devel.tasks.PluginUnderTestMetadata
import org.gradle.plugin.devel.tasks.ValidatePlugins

plugins {
    `java-gradle-plugin`
    groovy
}

apply(from = layout.settingsDirectory.file("../gradle/repository-coordinates.gradle.kts"))

dependencies {
    compileOnly(libs.jspecify)
    implementation("$group:build-guard-foundation")

    implementation(libs.cyclonedx.plugin)
    implementation(libs.errorprone.gradle.plugin)
    implementation(libs.license.report.plugin)
    implementation(libs.pitest.gradle.plugin)
    implementation(libs.spotless.plugin)

    testImplementation(libs.groovy.core) {
        version {
            strictly(libs.versions.groovy.get())
        }
    }
    testImplementation(libs.spock.core)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val groovyCoreJarName = Regex("""groovy-[0-9].*\.jar""")
val gradleGroovyCore = configurations.detachedConfiguration(dependencies.localGroovy())
    .filter { groovyCoreJarName.matches(it.name) }

sourceSets.named("test") {
    compileClasspath -= gradleGroovyCore
    runtimeClasspath -= gradleGroovyCore
}

val testParallelForks = providers.gradleProperty("prunus.test.maxParallelForks")
    .map(String::toInt)
    .getOrElse(maxOf(1, Runtime.getRuntime().availableProcessors() / 2))

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxParallelForks = testParallelForks
    testLogging {
        events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.processTestResources {
    from(layout.projectDirectory.file("gradle/libs.versions.toml"))
}

val repositoryPluginMetadata = tasks.named<PluginUnderTestMetadata>("pluginUnderTestMetadata") {
    outputDirectory.set(layout.buildDirectory.dir("test-kit/classpath-metadata"))
}

configurations.consumable("pluginTestMetadataElements") {
    attributes.attribute(Attribute.of("org.libprunus.plugin-test-metadata", String::class.java), "classpath")
    outgoing.capability("org.libprunus:build-logic-test-metadata:$version")
    outgoing.artifact(repositoryPluginMetadata.flatMap { it.outputDirectory.file("plugin-under-test-metadata.properties") }) {
        builtBy(repositoryPluginMetadata)
    }
}

val conventionFixtureArchive = tasks.register<Zip>("conventionFixtureArchive") {
    archiveClassifier.set("convention-fixtures")
    from("src/test/groovy") {
        include("**/TestKitBuild.groovy")
    }
    from("src/test/resources") { include("org/libprunus/buildlogic/fixture/observe-tasks.gradle") }
    from("gradle/libs.versions.toml")
}

configurations.consumable("conventionFixtureElements") {
    attributes.attribute(Attribute.of("org.libprunus.plugin-test-metadata", String::class.java), "fixtures")
    outgoing.capability("org.libprunus:build-logic-test-fixtures:$version")
    outgoing.artifact(conventionFixtureArchive)
}

tasks.named<Test>("test") {
    if (System.getProperty("os.name") == "Linux") {
        environment("LC_ALL", "POSIX")
        environment("PRUNUS_TEST_GRADLE_HOME", requireNotNull(gradle.gradleHomeDir).absolutePath)
    }
}

tasks.named<ValidatePlugins>("validatePlugins") {
    enableStricterValidation.set(true)
}

gradlePlugin {
    plugins {
        create("buildLogic") {
            id = "org.libprunus.build-logic"
            implementationClass = "org.libprunus.buildlogic.BuildLogicPlugin"
        }
        create("mavenJavaPublish") {
            id = "org.libprunus.maven-java-publish"
            implementationClass = "org.libprunus.buildlogic.MavenJavaPublishPlugin"
        }
        create("performanceTest") {
            id = "org.libprunus.performance-test"
            implementationClass = "org.libprunus.buildlogic.PerformanceTestPlugin"
        }
        create("pythonTestEnvironment") {
            id = "org.libprunus.python-test-environment"
            implementationClass = "org.libprunus.buildlogic.PythonTestEnvironmentPlugin"
        }
        create("pythonTest") {
            id = "org.libprunus.python-test"
            implementationClass = "org.libprunus.buildlogic.PythonTestPlugin"
        }
    }
}
