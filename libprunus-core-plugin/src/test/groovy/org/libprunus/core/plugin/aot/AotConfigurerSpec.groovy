package org.libprunus.core.plugin.aot

import java.nio.file.Path
import net.bytebuddy.build.gradle.AbstractByteBuddyTask
import org.gradle.api.GradleException
import org.gradle.api.ProjectConfigurationException
import org.gradle.api.UnknownDomainObjectException
import org.gradle.api.plugins.JavaLibraryPlugin
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.SourceSet
import org.gradle.testfixtures.ProjectBuilder
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.buildlogic.JavaBuildExtension
import spock.lang.Specification

class AotConfigurerSpec extends Specification {

    def "apply afterEvaluate validation accepts non-blank logRegistryClass when enabled is true"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-validate-ok").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        noExceptionThrown()
        project.tasks.findByName(PrunusPluginConstants.GENERATE_AOT_BINDING_TASK) != null
        project.tasks.findByName(PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK) != null
        project.tasks.findByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) != null
    }

    def "apply afterEvaluate raises ProjectConfigurationException wrapping GradleException when logRegistryClass is blank"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-validate-blank-type-${blank.replace(' ', '_').replace('\t', 't').replace('\n', 'n') ?: 'empty'}").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set(blank)

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        def ex = thrown(ProjectConfigurationException)
        ex.cause instanceof GradleException

        where:
        blank << ["", "   ", "\t\n"]
    }

    def "apply afterEvaluate exception message guides remediation when logRegistryClass is blank"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-validate-blank-message").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("")

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        def ex = thrown(ProjectConfigurationException)
        ex.cause.message.contains("logRegistryClass must be set when prunus.aot.enabled is true")
        ex.cause.message.contains("Either set logRegistryClass to a fully-qualified @LogRegistry class name")
        ex.cause.message.contains("leave enabled at its default (false) to disable AOT entirely")
    }

    def "apply afterEvaluate failure does not roll back previously registered tasks"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-validate-blank-tasks-intact").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("")

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        thrown(ProjectConfigurationException)
        project.tasks.findByName(PrunusPluginConstants.GENERATE_AOT_BINDING_TASK) != null
        project.tasks.findByName(PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK) != null
        project.tasks.findByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) != null
    }

    def "apply afterEvaluate validation reads provider-backed enabled flag at evaluation time"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-validate-provider-enabled").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(project.providers.provider { true })
        aot.logRegistryClass.set("")

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        def ex = thrown(ProjectConfigurationException)
        ex.cause instanceof GradleException
        ex.cause.message.contains("logRegistryClass must be set when prunus.aot.enabled is true")
    }

    def "apply wires no AOT pipeline and never validates when enabled is false even if logRegistryClass is blank"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-disabled-zero-intrusion-${blank.replace(' ', '_') ?: 'empty'}").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(false)
        aot.logRegistryClass.set(blank)

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        noExceptionThrown()
        project.tasks.findByName(PrunusPluginConstants.GENERATE_AOT_BINDING_TASK) == null
        project.tasks.findByName(PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK) == null
        project.tasks.findByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) == null
        project.tasks.withType(AbstractByteBuddyTask).isEmpty()

        where:
        blank << ["", "   "]
    }

    def "apply surfaces missing Java plugin extension at evaluation time and wires no AOT tasks"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-no-java-plugin").build()
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        def ex = thrown(ProjectConfigurationException)
        ex.cause instanceof UnknownDomainObjectException
        project.tasks.findByName(PrunusPluginConstants.GENERATE_AOT_BINDING_TASK) == null
        project.tasks.findByName(PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK) == null
        project.tasks.findByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK) == null
    }

    def "apply fails when main source set is removed"() {
        given:
        def project = ProjectBuilder.builder().withName("apply-no-main-source-set").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def javaExtension = project.extensions.getByType(JavaPluginExtension)
        javaExtension.sourceSets.remove(javaExtension.sourceSets.getByName("main"))
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()

        then:
        def ex = thrown(ProjectConfigurationException)
        ex.cause instanceof UnknownDomainObjectException
        ex.cause.message.contains("main") || (ex.cause.cause != null && ex.cause.cause.message.contains("main"))
    }

    def "apply wires sibling class and resource producers without the sibling JAR for the provider conflict scan"() {
        given:
        def root = ProjectBuilder.builder().withName("provider-conflict-producers").build()
        def consumer = ProjectBuilder.builder().withName("consumer").withParent(root).build()
        def provider = ProjectBuilder.builder().withName("provider").withParent(root).build()
        consumer.pluginManager.apply(JavaLibraryPlugin)
        provider.pluginManager.apply(JavaLibraryPlugin)
        provider.evaluate()

        consumer.dependencies.add("runtimeOnly", consumer.dependencies.project(path: provider.path))
        def aot = consumer.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = consumer.objects.newInstance(JavaBuildExtension)

        when:
        new AotConfigurer(consumer, aot, javaBuild).apply()
        consumer.evaluate()
        def task = consumer.tasks.getByName(PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK)
        def dependencyPaths = task.taskDependencies.getDependencies(task)*.path

        then:
        verifyAll {
            ":provider:compileJava" in dependencyPaths
            ":provider:processResources" in dependencyPaths
            !(":provider:jar" in dependencyPaths)
        }
    }

    def "portableRelativePath returns forward-slash relative path on POSIX"() {
        given:
        def projectDir = Path.of("/proj/root")
        def target = Path.of("/proj/root/build/classes/java/main")

        when:
        def result = AotConfigurer.portableRelativePath(projectDir, target)

        then:
        result == "build/classes/java/main"
        !result.contains("\\")
    }

    def "getJavaExtension returns JavaPluginExtension when Java plugin is applied"() {
        given:
        def project = ProjectBuilder.builder().withName("gje-with-java").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def configurer = new AotConfigurer(project, project.objects.newInstance(AotExtension), null)

        when:
        def result = configurer.getJavaExtension()

        then:
        result instanceof JavaPluginExtension
        result.sourceSets.findByName(SourceSet.MAIN_SOURCE_SET_NAME) != null
    }

    def "getMainSourceSet returns main SourceSet when Java plugin is applied"() {
        given:
        def project = ProjectBuilder.builder().withName("gmss-normal").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def configurer = new AotConfigurer(project, project.objects.newInstance(AotExtension), null)

        when:
        def result = configurer.getMainSourceSet()

        then:
        (result as SourceSet).name == SourceSet.MAIN_SOURCE_SET_NAME
    }

    def "resolveCoordinate unwraps providers and returns null when the resolved value is null"() {
        given:
        def project = ProjectBuilder.builder().withName("resolve-coordinate").build()

        expect:
        AotConfigurer.resolveCoordinate(null) == null
        AotConfigurer.resolveCoordinate(project.providers.provider { null }) == null
        AotConfigurer.resolveCoordinate("plain") == "plain"
        AotConfigurer.resolveCoordinate(project.providers.provider { "wrapped" }) == "wrapped"
    }

    def "resolveCoordinate propagates exceptions from provider evaluation without swallowing them"() {
        given:
        def project = ProjectBuilder.builder().withName("resolve-coordinate-throwing").build()
        def failingProvider = project.providers.provider { throw new RuntimeException("boom") }

        when:
        AotConfigurer.resolveCoordinate(failingProvider)

        then:
        def ex = thrown(RuntimeException)
        ex.message.contains("boom")
    }

}
