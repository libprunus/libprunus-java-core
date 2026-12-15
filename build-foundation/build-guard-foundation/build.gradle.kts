import com.diffplug.gradle.spotless.SpotlessExtension
import info.solidsoft.gradle.pitest.PitestPlugin
import info.solidsoft.gradle.pitest.PitestPluginExtension
import java.math.BigDecimal
import net.ltgt.gradle.errorprone.ErrorProneOptions
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    `java-library`
    `maven-publish`
    groovy
    jacoco
    alias(libs.plugins.errorprone)
    alias(libs.plugins.spotless)
    alias(libs.plugins.pitest)
}

apply(from = layout.settingsDirectory.file("../gradle/repository-coordinates.gradle.kts"))

val vocabularyOutput = layout.buildDirectory.file("generated/build-guards/java-vocabularies.json")
val generateGuardVocabulary = tasks.register<JavaExec>("generateGuardVocabulary") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.libprunus.buildguard.report.GuardVocabulary")
    outputs.file(vocabularyOutput)
    args(version, vocabularyOutput.get().asFile)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            artifact(vocabularyOutput) {
                classifier = "guard-vocabulary"
                extension = "json"
                builtBy(generateGuardVocabulary)
            }
        }
        withType<MavenPublication>().configureEach {
            pom {
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
            }
        }
    }
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

dependencies {
    api(libs.jspecify)
    api(libs.archunit)
    compileOnly(libs.groovy.core)
    api(libs.icu4j)
    api(libs.jackson.core)
    compileOnly(gradleApi())
    compileOnly(libs.errorprone.gradle.plugin)
    compileOnly(libs.pitest.gradle.plugin)
    implementation(libs.jackson.databind) {
        version { require(libs.versions.jackson.get()) }
    }
    add("errorprone", libs.errorprone.core)
    add("errorprone", libs.nullaway)
    testImplementation(libs.groovy.core) {
        version { strictly(libs.versions.groovy.get()) }
    }
    testImplementation(libs.spock.core)
    testImplementation(libs.junit.platform.launcher)
    testImplementation(libs.errorprone.gradle.plugin)
    testImplementation(libs.pitest.gradle.plugin)
    testImplementation(gradleApi())
    testImplementation(gradleTestKit())
}

val mainCompileTaskName = sourceSets["main"].compileJavaTaskName

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(
        listOf("-parameters", "-Xlint:all,-serial,-processing,-classfile,-this-escape", "-Werror"),
    )

    val errorProne = (options as ExtensionAware).extensions.getByType<ErrorProneOptions>()
    errorProne.disableAllChecks.set(true)
    errorProne.error("NullAway")
    errorProne.option("NullAway:OnlyNullMarked", "true")
    errorProne.option("NullAway:JSpecifyMode", "true")
    errorProne.error("MissingCasesInEnumSwitch")
    if (name == mainCompileTaskName) {
        errorProne.error("RequireExplicitNullMarking")
    }
}

tasks.withType<Javadoc>().configureEach {
    val doclet = options as StandardJavadocDocletOptions
    doclet.encoding = "UTF-8"
    doclet.charSet = "UTF-8"
    doclet.docEncoding = "UTF-8"
    doclet.addBooleanOption("Xdoclint:all,-missing", true)
}

configure<SpotlessExtension> {
    java {
        target("src/**/*.java")
        targetExclude("**/build/generated/**/*.java")

        palantirJavaFormat()
        removeUnusedImports()
        importOrder()
        trimTrailingWhitespace()
        endWithNewline()
    }

    kotlinGradle {
        target("**/*.gradle.kts")
        targetExclude("**/build/**")

        trimTrailingWhitespace()
        endWithNewline()
    }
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

tasks.processTestResources {
    from(stageFixtureSpockConfiguration)
}

val maxParallelForks = providers.gradleProperty("prunus.test.maxParallelForks")
    .map(String::toInt)
    .getOrElse(maxOf(1, Runtime.getRuntime().availableProcessors() / 2))

// ProjectBuilder needs reflective access to java.lang.
val projectBuilderJvmArg = "--add-opens=java.base/java.lang=ALL-UNNAMED"

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    this.maxParallelForks = maxParallelForks
    jvmArgs(projectBuilderJvmArg)
    finalizedBy(tasks.withType<JacocoReport>())
}

tasks.withType<JacocoReport>().configureEach {
    reports {
        csv.required.set(false)
        html.required.set(true)
        xml.required.set(true)
    }
}

tasks.withType<JacocoCoverageVerification>().configureEach {
    mustRunAfter(tasks.withType<Test>())

    violationRules {
        // Report-only coverage; PIT gates mutation coverage.
        isFailOnViolation = false
        rule {
            setEnabled(true)
            listOf("INSTRUCTION", "LINE", "BRANCH").forEach { metric ->
                limit {
                    counter = metric
                    value = "COVEREDRATIO"
                    minimum = BigDecimal("0.9")
                }
            }
        }
    }
}

configure<PitestPluginExtension> {
    pitestVersion.set(libs.versions.pitest.core)
    junit5PluginVersion.set(libs.versions.pitest.junit5)
    threads.convention(maxParallelForks)
    mutationThreshold.set(70)
    outputFormats.set(listOf("XML", "HTML"))
    failWhenNoMutations.set(false)
    jvmArgs.add(projectBuilderJvmArg)
}

val compiledTestClasses = sourceSets["test"].output.classesDirs.asFileTree.matching {
    include("**/*.class")
}

val pitestTask = tasks.named(PitestPlugin.PITEST_TASK_NAME) {
    dependsOn(tasks.named("testClasses"))
    mustRunAfter(tasks.withType<Test>())
    onlyIf("the project has compiled test classes") {
        !compiledTestClasses.isEmpty
    }
}

tasks.check {
    dependsOn(tasks.withType<JacocoCoverageVerification>(), pitestTask)
}
