import java.nio.file.Files
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.specs.Spec
import org.gradle.api.tasks.testing.Test
import org.libprunus.buildguard.table.ModuleTableBindings
import org.libprunus.buildguard.wiring.ModuleRuleBindings
import org.libprunus.buildlogic.AggregateBuildGuardReceipts

val buildLogic = gradle.includedBuild("build-logic")
val foundation = gradle.includedBuild("build-foundation")
val includedRoots = gradle.includedBuilds
val includedVerification = listOf(
    foundation.task(":test"),
    foundation.task(":build-guard-foundation:check"),
    buildLogic.task(":test")
)
val aggregateReceipts = AggregateBuildGuardReceipts.register(project)
val check = tasks.register("check") {
    includedVerification.forEach { dependsOn(it) }
    dependsOn(buildLogic.task(":validatePlugins"))
    dependsOn(aggregateReceipts)
    includedRoots.forEach { included ->
        val directory = included.projectDir.toPath()
        if (Files.exists(directory.resolve(ModuleTableBindings.MODULE_FILE))) {
            val manifest = ModuleRuleBindings.Manifest.read(directory, ":")
            if (manifest.selection().isNotEmpty()) {
                dependsOn(included.task(":verifyBuildGuards"))
            }
        }
    }
}

subprojects {
    pluginManager.withPlugin("org.libprunus.performance-test") {
        tasks.withType(Test::class.java)
            .named(Spec<String> { it == "performanceTest" })
            .configureEach { dependsOn(includedVerification) }
    }
}

listOf("spotlessApply", "clean", "build").forEach { taskName ->
    tasks.register(taskName) {
        dependsOn(foundation.task(":build-guard-foundation:$taskName"))
    }
}
tasks.named("build") { dependsOn(check) }

subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    licenses {
                        license {
                            name = "The Apache License, Version 2.0"
                            url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                        }
                    }
                }
            }
        }
    }
}

dependencyAnalysis {
    structure {
        bundle("spring") {
            includeGroup("org.springframework.boot")
            includeGroup("org.springframework")
        }
    }
}
