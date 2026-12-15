import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.api.attributes.Bundling
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.publish.maven.tasks.GenerateMavenPom
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

val consumerRuntimeView = configurations.create("consumerRuntimeView") {
    isCanBeResolved = true
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, Category.LIBRARY))
        attribute(
            LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
            objects.named(LibraryElements::class.java, LibraryElements.JAR)
        )
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling::class.java, Bundling.EXTERNAL))
    }
}

pitest {
    // Reads build outputs through test-task system properties that PIT minions do not receive.
    excludedTestClasses.add("org.libprunus.document.rendering.RenderingPublishedConsumerIntegrationSpec")
}

dependencies {
    api(project(":libprunus-json"))
    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.logback.classic)
    add(consumerRuntimeView.name, project(":libprunus-document-rendering"))
}

val consumerRuntimeModules = consumerRuntimeView.incoming.resolutionResult.rootComponent.map { root ->
    WriteConsumerRuntimeModules.moduleCoordinates(root)
}

val writeConsumerRuntimeModules = tasks.register<WriteConsumerRuntimeModules>("writeConsumerRuntimeModules") {
    modules.set(consumerRuntimeModules)
    outputFile.set(layout.buildDirectory.file("consumer-view/runtime-modules.txt"))
}

val publishedPomFile = tasks.named<GenerateMavenPom>("generatePomFileForMavenJavaPublication")
    .map { it.destination }

tasks.named<Test>("test") {
    val arguments = objects.newInstance<RenderingConsumerArguments>()
    arguments.consumerRuntimeModules.set(writeConsumerRuntimeModules.flatMap { it.outputFile })
    arguments.publishedPom.fileProvider(publishedPomFile)
    jvmArgumentProviders.add(arguments)
}

@CacheableTask
abstract class WriteConsumerRuntimeModules : DefaultTask() {
    @get:Input
    abstract val modules: ListProperty<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun write() {
        val output = outputFile.get().asFile
        output.parentFile.mkdirs()
        output.writeText(modules.get().joinToString(separator = "") { "$it\n" })
    }

    companion object {
        fun moduleCoordinates(root: ResolvedComponentResult): List<String> {
            val modules = sortedSetOf<String>()
            val visited = mutableSetOf<ComponentIdentifier>()
            // The self dependency can select the same component as the resolution root.
            val pending = ArrayDeque(root.dependencies)
            while (pending.isNotEmpty()) {
                when (val dependency = pending.removeFirst()) {
                    is ResolvedDependencyResult -> {
                        val component = dependency.selected
                        if (visited.add(component.id)) {
                            if (hasLibraryVariant(component)) {
                                val module = requireNotNull(component.moduleVersion) {
                                    "No module identifier for ${component.id.displayName}"
                                }.module
                                modules.add("${module.group}:${module.name}")
                            }
                            pending.addAll(component.dependencies)
                        }
                    }
                    is UnresolvedDependencyResult -> throw dependency.failure
                }
            }
            return modules.toList()
        }

        private fun hasLibraryVariant(component: ResolvedComponentResult): Boolean =
            component.variants.any { variant ->
                val attributes = variant.attributes
                // Resolved variants can expose category under a String-valued key.
                val key = attributes.keySet().firstOrNull { it.name == Category.CATEGORY_ATTRIBUTE.name }
                    ?: return@any false
                when (val category = attributes.getAttribute(key)) {
                    is Category -> category.name == Category.LIBRARY
                    is String -> category == Category.LIBRARY
                    else -> false
                }
            }
    }
}

abstract class RenderingConsumerArguments : CommandLineArgumentProvider {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val consumerRuntimeModules: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val publishedPom: RegularFileProperty

    override fun asArguments(): Iterable<String> = listOf(
        "-Drendering.consumerRuntimeModules=${consumerRuntimeModules.get().asFile.absolutePath}",
        "-Drendering.publishedPom=${publishedPom.get().asFile.absolutePath}"
    )
}
