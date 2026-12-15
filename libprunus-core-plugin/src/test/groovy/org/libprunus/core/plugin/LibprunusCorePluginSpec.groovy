package org.libprunus.core.plugin

import info.solidsoft.gradle.pitest.PitestPlugin
import info.solidsoft.gradle.pitest.PitestPluginExtension
import java.nio.file.Files
import net.bytebuddy.build.gradle.AbstractByteBuddyTask
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.plugins.GroovyPlugin
import org.gradle.api.plugins.JavaLibraryPlugin
import org.gradle.api.plugins.JavaPlugin
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testing.jacoco.plugins.JacocoPlugin
import org.libprunus.core.plugin.aot.AotExtension
import org.libprunus.core.plugin.aot.AotMode
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.aot.task.GenerateLibraryWhitelistTask
import org.libprunus.core.plugin.buildlogic.JavaBuildExtension
import spock.lang.Specification

class LibprunusCorePluginSpec extends Specification {

    def "apply registers prunus extension with nested aot and javaBuild"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-extension").build()
        def plugin = new LibprunusCorePlugin()

        when:
        plugin.apply(project)

        then:
        def prunus = project.extensions.findByName("prunus")
        prunus instanceof PrunusExtension
        ((PrunusExtension) prunus).aot instanceof AotExtension
        ((PrunusExtension) prunus).javaBuild instanceof JavaBuildExtension
    }

    def "apply wires javaBuildLogic side effects (jacoco plus java plus spotless tasks)"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-javabuild").build()
        def plugin = new LibprunusCorePlugin()

        when:
        plugin.apply(project)
        project.evaluate()

        then:
        project.plugins.hasPlugin(JacocoPlugin)
        project.plugins.hasPlugin(JavaPlugin)
        !project.plugins.hasPlugin(JavaLibraryPlugin)
        project.tasks.findByName("spotlessJava") != null
        project.tasks.findByName("spotlessKotlinGradle") != null
    }

    def "javaBuild applies pitest by default and binds it to check as a gate ordered after test"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-pitest-default").build()
        def plugin = new LibprunusCorePlugin()

        when:
        plugin.apply(project)
        project.evaluate()

        then: "pitest is applied with the convention threshold and no-mutations leniency"
        project.plugins.hasPlugin(PitestPlugin)
        def pitest = project.extensions.getByType(PitestPluginExtension)
        pitest.mutationThreshold.get() == 70
        pitest.threads.get() == project.tasks.getByName("test").maxParallelForks
        !pitest.failWhenNoMutations.get()

        and: "check depends on the pitest task, which is sequenced after test"
        def pitestTask = project.tasks.getByName("pitest")
        project.tasks.getByName("check").taskDependencies
                .getDependencies(project.tasks.getByName("check")).contains(pitestTask)
        pitestTask.mustRunAfter.getDependencies(pitestTask).contains(project.tasks.getByName("test"))
    }

    def "javaBuild keeps pitest runnable on demand but does not gate check when pitestCheckEnabled is false"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-pitest-off").build()
        def plugin = new LibprunusCorePlugin()

        when:
        plugin.apply(project)
        ((PrunusExtension) project.extensions.getByName("prunus")).javaBuild.pitestCheckEnabled.set(false)
        project.evaluate()

        then: "the pitest task still exists and nothing skips a manual run"
        project.plugins.hasPlugin(PitestPlugin)
        def pitestTask = project.tasks.getByName("pitest")
        pitestTask.onlyIf.isSatisfiedBy(pitestTask)

        and: "check is not gated by pitest"
        project.tasks.getByName("check").taskDependencies
                .getDependencies(project.tasks.getByName("check")).every { it.name != "pitest" }
    }

    def "the mutation threshold follows the consumer extension and rejects a direct PIT override"() {
        given:
        def project = ProjectBuilder.builder().build()
        new LibprunusCorePlugin().apply(project)
        def threshold = project.extensions.getByType(PitestPluginExtension).mutationThreshold
        project.extensions.getByType(PrunusExtension).javaBuild.mutationThreshold.set(85)

        when:
        threshold.set(90)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains('mutationThreshold')
        threshold.get() == 85
    }

    def "apply wires aotConfigurer side effects (byteBuddy plus three aot tasks) when aot is enabled"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-aot").build()
        def plugin = new LibprunusCorePlugin()
        withJavaSource(project)

        when:
        plugin.apply(project)
        def prunus = (PrunusExtension) project.extensions.getByName("prunus")
        prunus.aot.enabled.set(true)
        prunus.aot.logRegistryClass.set("com.example.SampleRegistry")
        project.evaluate()

        then:
        project.tasks.findByName("byteBuddy") != null
        project.tasks.findByName(PrunusPluginConstants.GENERATE_AOT_BINDING_TASK) != null
        project.tasks.findByName(PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK) != null
        project.tasks.findByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) != null
    }

    def "apply does not leak unrelated build infrastructure (groovy plugin and spotlessGroovy task absent)"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-no-leak").build()
        def plugin = new LibprunusCorePlugin()

        when:
        plugin.apply(project)
        project.evaluate()

        then:
        !project.plugins.hasPlugin(GroovyPlugin)
        project.tasks.findByName("spotlessGroovy") == null
    }

    def "apply does not register nested aot and javaBuild as project extensions"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-no-nested-leak").build()
        def plugin = new LibprunusCorePlugin()

        when:
        plugin.apply(project)

        then:
        project.extensions.findByName("aot") == null
        project.extensions.findByName("javaBuild") == null
    }

    def "prunus dsl forwards aot and javaBuild closures to nested extensions"() {
        given:
        def project = ProjectBuilder.builder().withName("libprunus-core-plugin-dsl").build()
        new LibprunusCorePlugin().apply(project)
        def prunus = (PrunusExtension) project.extensions.getByName("prunus")

        when:
        prunus.aot { aot ->
            aot.enabled.set(true)
            aot.logRegistryClass.set("sample.Registry")
        }
        prunus.javaBuild { javaBuild ->
            javaBuild.targetJavaVersion.set(21)
        }

        then:
        prunus.aot.enabled.get()
        prunus.aot.logRegistryClass.get() == "sample.Registry"
        prunus.javaBuild.targetJavaVersion.get() == 21
    }

    def "aot pipeline registers no byteBuddy task in application mode when aot.enabled is false"() {
        given:
        def project = ProjectBuilder.builder().withName("aot-pipeline-disabled-application").build()

        when:
        applyAotPipeline(project, false, AotMode.APPLICATION)

        then:
        project.tasks.withType(AbstractByteBuddyTask).isEmpty()
    }

    def "aot pipeline registers no whitelist task in library mode when aot.enabled is false"() {
        given:
        def project = ProjectBuilder.builder().withName("aot-pipeline-disabled-library").build()

        when:
        applyAotPipeline(project, false, AotMode.LIBRARY)

        then:
        project.tasks.findByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) == null
    }

    def "aot pipeline byteBuddy task executes in application mode when aot.enabled is true"() {
        given:
        def project = ProjectBuilder.builder().withName("aot-pipeline-enabled-application").build()

        when:
        applyAotPipeline(project, true, AotMode.APPLICATION)
        Task task = project.tasks.withType(AbstractByteBuddyTask).first()

        then:
        task.onlyIf.isSatisfiedBy(task)
    }

    def "aot pipeline whitelist task executes in library mode when aot.enabled is true"() {
        given:
        def project = ProjectBuilder.builder().withName("aot-pipeline-enabled-library").build()

        when:
        applyAotPipeline(project, true, AotMode.LIBRARY)
        Task task = project.tasks.getByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) as GenerateLibraryWhitelistTask

        then:
        task.onlyIf.isSatisfiedBy(task)
    }

    private static void applyAotPipeline(Project project, boolean enabled, AotMode mode) {
        def plugin = new LibprunusCorePlugin()
        withJavaSource(project)
        plugin.apply(project)
        def prunus = (PrunusExtension) project.extensions.getByName("prunus")
        prunus.aot.enabled.set(enabled)
        prunus.aot.logRegistryClass.set("com.example.SampleRegistry")
        prunus.aot.mode.set(mode)
        project.evaluate()
    }

    private static void withJavaSource(Project project) {
        def source = project.projectDir.toPath().resolve("src/main/java/sample/Sample.java")
        Files.createDirectories(source.parent)
        Files.writeString(source, "package sample;\npublic class Sample {}\n")
    }
}
