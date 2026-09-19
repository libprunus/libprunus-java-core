import org.gradle.api.tasks.WriteProperties

plugins {
    id("org.libprunus.build-logic")

    `java-gradle-plugin`
    `maven-publish`
}

val integrationTestCoreVersion = "0.0.1-integration-test"

// TestKit samples resolve libprunus-core as a bare jar from a build-local Maven repo (metadataSources { artifact() }),
// avoiding an includeBuild composite that reconfigures every module per build().
val integrationTestCore by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

dependencies {
    implementation(project(":libprunus-core"))
    api(libs.byte.buddy)
    implementation(libs.byte.buddy.gradle.plugin)
    implementation(libs.errorprone.gradle.plugin)
    implementation(libs.license.report.plugin)
    implementation(libs.pitest.gradle.plugin)
    implementation(libs.spotless.plugin)

    testImplementation(gradleTestKit())
    testImplementation(libs.logback.classic)
    testImplementation(libs.cfr)

    integrationTestCore(project(":libprunus-core"))
}

val generateToolVersions by tasks.registering(WriteProperties::class) {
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

val generateSampleDependencyVersions by tasks.registering(WriteProperties::class) {
    property("slf4j", libs.versions.slf4j.get())
    property("logback", libs.versions.logback.get())
    property("libprunus-core", integrationTestCoreVersion)
    destinationFile.set(layout.buildDirectory.file("generated/sample-dependency-versions/libprunus-sample-dependency-versions.properties"))
}

tasks.processTestResources {
    from(generateSampleDependencyVersions)
}

val installCoreToIntegrationTestRepo by tasks.registering(Copy::class) {
    from(integrationTestCore) { rename { "libprunus-core-$integrationTestCoreVersion.jar" } }
    into(layout.buildDirectory.dir("integration-test-repo/org/libprunus/libprunus-core/$integrationTestCoreVersion"))
}

tasks.withType<Test>().configureEach { dependsOn(installCoreToIntegrationTestRepo) }
tasks.named("pitest") { dependsOn(installCoreToIntegrationTestRepo) }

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
    mainClass.set("org.libprunus.core.plugin.aot.log.testutil.AotBytecodeInspector")
    args(layout.buildDirectory.get().dir("aot-inspection").asFile.absolutePath)
}
