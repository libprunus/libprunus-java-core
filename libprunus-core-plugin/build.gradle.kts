import info.solidsoft.gradle.pitest.PitestTask
import net.ltgt.gradle.errorprone.ErrorProneOptions
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.WriteProperties
import org.gradle.jvm.toolchain.JavaCompiler
import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("org.libprunus.build-logic")

    `java-gradle-plugin`
    `maven-publish`
}

val integrationTestCoreVersion = "0.0.1-integration-test"

// TestKit samples resolve libprunus-core as a bare jar from a build-local Maven repo (metadataSources { artifact() }),
// avoiding an includeBuild composite that reconfigures every module per build().
val integrationTestCore = configurations.create("integrationTestCore") {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

val publicationDefinitionDependencies = configurations.dependencyScope("publicationDefinitionDependencies")
val publicationDefinitions = configurations.resolvable("publicationDefinitions") {
    extendsFrom(publicationDefinitionDependencies.get())
    isTransitive = false
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
}
tasks.withType<org.libprunus.buildguard.wiring.CheckPublicationContents>().configureEach {
    definitionArchives.from(publicationDefinitions)
}

val repositoryPluginMetadataDependencies = configurations.dependencyScope("repositoryPluginMetadataDependencies")
val repositoryPluginMetadata = configurations.resolvable("repositoryPluginMetadata") {
    extendsFrom(repositoryPluginMetadataDependencies.get())
    isTransitive = false
    attributes.attribute(Attribute.of("org.libprunus.plugin-test-metadata", String::class.java), "classpath")
}

val conventionFixtureDependencies = configurations.dependencyScope("conventionFixtureDependencies")
val conventionFixtures = configurations.resolvable("conventionFixtures") {
    extendsFrom(conventionFixtureDependencies.get())
    isTransitive = false
    attributes.attribute(Attribute.of("org.libprunus.plugin-test-metadata", String::class.java), "fixtures")
}

dependencies {
    add(publicationDefinitionDependencies.name, libs.shadow.plugin)
    add(publicationDefinitionDependencies.name, libs.spring.boot.plugin)
    add(conventionFixtureDependencies.name, "org.libprunus:build-logic") {
        capabilities { requireCapability("org.libprunus:build-logic-test-fixtures") }
    }
    add(repositoryPluginMetadataDependencies.name, "org.libprunus:build-logic") {
        capabilities {
            requireCapability("org.libprunus:build-logic-test-metadata")
        }
    }
    implementation(project(":libprunus-core"))
    implementation("${project.group}:build-guard-foundation:${project.version}")
    api(libs.byte.buddy)
    implementation(libs.byte.buddy.gradle.plugin)
    compileOnly(libs.errorprone.core)
    implementation(libs.errorprone.gradle.plugin)
    implementation(libs.license.report.plugin)
    implementation(libs.pitest.gradle.plugin)
    implementation(libs.spotless.plugin)

    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(gradleTestKit())
    testImplementation(libs.logback.classic)
    testImplementation(libs.cfr)

    integrationTestCore(project(":libprunus-core"))
}

class CheckerCompilerImage(
    @get:Nested val compiler: Provider<JavaCompiler>
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> =
        listOf("--system", compiler.get().metadata.installationPath.asFile.absolutePath)
}

val checkerSource = "org/libprunus/core/plugin/buildlogic/ExplicitEnumLabels.java"
val mainSources = sourceSets.main.get()
val checkerCompiler = javaToolchains.compilerFor(java.toolchain)
val compileEnumChecker = tasks.register<JavaCompile>("compileEnumChecker") {
    javaCompiler.set(checkerCompiler)
    source(mainSources.java.matching { include(checkerSource) })
    classpath = mainSources.compileClasspath
    destinationDirectory.set(layout.buildDirectory.dir("classes/enum-checker/main"))
    val checkerTarget = JavaVersion.VERSION_21.toString()
    options.release.unset()
    sourceCompatibility = checkerTarget
    targetCompatibility = checkerTarget
    options.compilerArgumentProviders.add(CheckerCompilerImage(checkerCompiler))
    options.compilerArgs.addAll(listOf(
        "--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED",
        "--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
        "--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED"
    ))
    options.annotationProcessorPath = mainSources.annotationProcessorPath
    val checks = (options as ExtensionAware).extensions.getByType<ErrorProneOptions>()
    checks.enabled.set(true)
    checks.error("RequireExplicitNullMarking")
}
tasks.compileJava {
    exclude(checkerSource)
}
val checkerClasses = compileEnumChecker.flatMap { it.destinationDirectory }
(mainSources.output.classesDirs as ConfigurableFileCollection).from(checkerClasses)
tasks.named("classes") { dependsOn(compileEnumChecker) }
tasks.withType<org.libprunus.buildguard.wiring.CheckPublicationContents>().configureEach {
    compiledClasses.from(checkerClasses)
}

tasks.named<Test>("test") {
    inputs.files(publicationDefinitions).withPropertyName("publicationDefinitionArchives").withPathSensitivity(PathSensitivity.NONE)
}

val generateToolVersions = tasks.register<WriteProperties>("generateToolVersions") {
    property("errorprone-core", libs.versions.errorprone.core.get())
    property("nullaway", libs.versions.nullaway.get())
    property("jspecify", libs.versions.jspecify.get())
    property("spock", libs.versions.spock.get())
    property("groovy", libs.versions.groovy.get())
    property("pitest", libs.versions.pitest.core.get())
    property("pitest-junit5", libs.versions.pitest.junit5.get())
    destinationFile.set(layout.buildDirectory.file("generated/tool-versions/libprunus-tool-versions.properties"))
}

tasks.processResources {
    from(generateToolVersions)
}

val stageFixtureSpockConfiguration = tasks.register("stageFixtureSpockConfiguration") {
    val configuration = layout.buildDirectory.file("generated/fixture-spock/SpockConfig.groovy")
    val contents = layout.buildDirectory.dir("test-fixtures").map { directory ->
        "tempdir { baseDir java.nio.file.Files.createDirectories(java.nio.file.Path.of(java.net.URI.create('${directory.asFile.toURI()}'))) }\n"
    }
    inputs.property("contents", contents)
    outputs.file(configuration)
    doLast {
        val target = configuration.get().asFile
        target.parentFile.mkdirs()
        target.writeText(contents.get())
    }
}

val conventionFixtureFiles = conventionFixtures.map { files -> zipTree(files.singleFile) }

tasks.compileTestGroovy {
    dependsOn(conventionFixtures)
    source(conventionFixtureFiles.map { it.matching { include("**/*.groovy") } })
}

tasks.processTestResources {
    from(repositoryPluginMetadata) {
        rename { "repository-plugin-under-test-metadata.properties" }
    }
    dependsOn(conventionFixtures)
    from(conventionFixtureFiles) { exclude("**/*.groovy") }
    from(stageFixtureSpockConfiguration)
}

val generateSampleDependencyVersions = tasks.register<WriteProperties>("generateSampleDependencyVersions") {
    property("slf4j", libs.versions.slf4j.get())
    property("logback", libs.versions.logback.get())
    property("libprunus-core", integrationTestCoreVersion)
    destinationFile.set(layout.buildDirectory.file("generated/sample-dependency-versions/libprunus-sample-dependency-versions.properties"))
}

tasks.processTestResources {
    from(generateSampleDependencyVersions)
}

val installCoreToIntegrationTestRepo = tasks.register<Copy>("installCoreToIntegrationTestRepo") {
    from(integrationTestCore) { rename { "libprunus-core-$integrationTestCoreVersion.jar" } }
    into(layout.buildDirectory.dir("integration-test-repo/org/libprunus/libprunus-core/$integrationTestCoreVersion"))
}

tasks.withType<Test>().configureEach { dependsOn(installCoreToIntegrationTestRepo) }
class MutationUnitArguments(@get:Input val mutationsPerWorker: Int) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("--mutationUnitSize=$mutationsPerWorker")
}

tasks.named<PitestTask>("pitest") {
    // In-process TestKit leaves class loaders for PIT to revisit on each redefinition.
    argumentProviders.add(MutationUnitArguments(8))
    dependsOn(installCoreToIntegrationTestRepo)
}

gradlePlugin {
    plugins {
        create("libprunusCorePlugin") {
            id = "org.libprunus.libprunus-core-plugin"
            implementationClass = "org.libprunus.core.plugin.LibprunusCorePlugin"
        }
    }
}

tasks.register<JavaExec>("inspectAotBytecode") {
    group = "verification"
    description =
        "Dumps AOT-transformed class files, javap disassembly, and cfr-decompiled sources to build/aot-inspection for human review"
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.libprunus.core.plugin.aot.log.fixture.AotBytecodeInspector")
    args(layout.buildDirectory.get().dir("aot-inspection").asFile.absolutePath)
}
