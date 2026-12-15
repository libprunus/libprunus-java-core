package org.libprunus.core.plugin.aot

import java.nio.file.Files
import net.bytebuddy.build.gradle.AbstractByteBuddyTask
import net.bytebuddy.build.gradle.ByteBuddyTask
import net.bytebuddy.build.gradle.ByteBuddyTaskExtension
import org.gradle.api.Project
import org.gradle.api.plugins.JavaLibraryPlugin
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.testfixtures.ProjectBuilder
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.buildlogic.JavaBuildExtension
import spock.lang.Specification
import spock.lang.TempDir

class AotConfigurerByteBuddyIntegrationSpec extends Specification {

    @TempDir
    File tempDir

    def "testByteBuddy task is not created when configureByteBuddy is called"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-no-test-bytebuddy").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def configurer = new AotConfigurer(project, aot, javaBuild)

        when:
        configurer.configureByteBuddy()
        project.evaluate()

        then:
        project.tasks.withType(AbstractByteBuddyTask).size() == 1
        project.tasks.withType(AbstractByteBuddyTask).first().name == "byteBuddy"
        project.tasks.findByName("testByteBuddy") == null
    }

    def "tasks consuming woven classes depend on the main byteBuddy task only when byte-buddy created it and never on other byte-buddy tasks"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-woven-consumer-${consumerTaskName}-${withJavaSources}").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        project.tasks.register("integrationTestByteBuddy", ByteBuddyTask)
        if (withJavaSources) {
            withJavaSource(project)
        }
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()
        def consumerTask = project.tasks.getByName(consumerTaskName)
        def dependencyNames = consumerTask.taskDependencies.getDependencies(consumerTask)*.name

        then:
        dependencyNames.contains("byteBuddy") == withJavaSources
        !dependencyNames.contains("integrationTestByteBuddy")

        where:
        [consumerTaskName, withJavaSources] << [
                ["classes", PrunusPluginConstants.GENERATE_AOT_BINDING_TASK, PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK],
                [true, false]
        ].combinations()
    }

    def "main classesDirs name the byteBuddy task as producer so tasks reading them directly need no explicit dependency"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-classes-dirs-producer-${withJavaSources}").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        if (withJavaSources) {
            withJavaSource(project)
        }
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)

        when:
        new AotConfigurer(project, aot, javaBuild).apply()
        project.evaluate()
        def classesDirs = project.extensions.getByType(JavaPluginExtension).sourceSets.main.output.classesDirs
        def producerNames = classesDirs.buildDependencies.getDependencies(null)*.name

        then:
        producerNames.contains("byteBuddy") == withJavaSources
        producerNames.contains("compileJava")

        where:
        withJavaSources << [true, false]
    }

    def "byteBuddy task onlyIf evaluates to false when aot enabled is not explicitly set"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-onlyif-default").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def aot = project.objects.newInstance(AotExtension)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def configurer = new AotConfigurer(project, aot, javaBuild)

        when:
        configurer.configureByteBuddy()
        project.evaluate()
        def task = project.tasks.withType(AbstractByteBuddyTask).first()

        then:
        !task.onlyIf.isSatisfiedBy(task)
    }

    def "byteBuddy runtimeClasspath reflects mode at evaluation time"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-cp-${mode}").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def dummyJar = new File(tempDir, "dep-${mode}.jar")
        dummyJar.createNewFile()
        project.dependencies.add("runtimeOnly", project.files(dummyJar))
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        aot.mode.set(mode)
        def configurer = new AotConfigurer(project, aot, javaBuild)

        when:
        configurer.configureByteBuddy()
        project.evaluate()
        def task = project.tasks.getByName("byteBuddy") as AbstractByteBuddyTask
        def files = task.inputs.files.files

        then:
        files.any { it.absolutePath == dummyJar.absolutePath } == expectJarPresent

        where:
        mode                || expectJarPresent
        AotMode.APPLICATION || true
        AotMode.LIBRARY     || false
    }

    def "configureByteBuddy resolves runtimeClasspath lazily against mode changes before task query"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-lazy-classpath-mode").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def dummyJar = new File(tempDir, "lazy-dep.jar")
        dummyJar.createNewFile()
        project.dependencies.add("runtimeOnly", project.files(dummyJar))
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        aot.mode.set(AotMode.APPLICATION)
        def configurer = new AotConfigurer(project, aot, javaBuild)

        when:
        configurer.configureByteBuddy()
        aot.mode.set(AotMode.LIBRARY)
        project.evaluate()
        def task = project.tasks.getByName("byteBuddy") as AbstractByteBuddyTask
        def files = task.inputs.files.files

        then:
        !files.any { it.absolutePath == dummyJar.absolutePath }
    }

    def "byteBuddy task exposes the configured registry class as an AOT input property"() {
        when:
        def actual = byteBuddyTaskInputProperty("cb-input-property-registry", PrunusPluginConstants.AOT_INPUT_REGISTRY_CLASS)

        then:
        actual == "sample.Registry"
    }

    def "byteBuddy task exposes the main classes output directory as an AOT input property"() {
        when:
        def actual = byteBuddyTaskInputProperty("cb-input-property-classes-output", PrunusPluginConstants.AOT_INPUT_CLASSES_OUTPUT_DIR)

        then:
        actual != null
        (actual as String).replace('\\', '/').contains("classes/java/main")
    }

    private static Object byteBuddyTaskInputProperty(String projectName, String propertyKey) {
        def project = ProjectBuilder.builder().withName(projectName).build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def configurer = new AotConfigurer(project, aot, javaBuild)
        configurer.configureByteBuddy()
        project.evaluate()
        def task = project.tasks.getByName("byteBuddy") as AbstractByteBuddyTask
        return task.inputs.properties.get(propertyKey)
    }

    def "configureByteBuddy writes empty registry argument when logRegistryClass is left unset and aot is disabled"() {
        given:
        def project = ProjectBuilder.builder().withName("byte-buddy-empty-registry").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        def configurer = new AotConfigurer(project, aot, javaBuild)

        when:
        configurer.configureByteBuddy()
        project.evaluate()
        def byteBuddy = project.extensions.getByType(ByteBuddyTaskExtension)
        def transformationArguments = byteBuddy.transformations.first().arguments

        then:
        transformationArguments.size() == 2
        transformationArguments*.value == ["", ""]
    }

    def "configureByteBuddy registers a typed transformation with config-time registry argument"() {
        given:
        def project = ProjectBuilder.builder().withName("byte-buddy-configure").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        aot.logRegistryClass.set("com.example.SampleRegistry")
        def configurer = new AotConfigurer(project, aot, javaBuild)

        when:
        configurer.configureByteBuddy()
        project.evaluate()
        def byteBuddy = project.extensions.getByType(ByteBuddyTaskExtension)
        def transformationArguments = byteBuddy.transformations.first().arguments

        then:
        byteBuddy.transformations.size() == 1
        byteBuddy.transformations.first().plugin == AotClassFileDispatcher
        transformationArguments.size() == 2
        transformationArguments*.value == ["com.example.SampleRegistry", ""]
    }

    def "dispatcher argument reflects the registry set after project evaluation"() {
        given:
        def project = ProjectBuilder.builder().withName("byte-buddy-late-registry").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        def configurer = new AotConfigurer(project, aot, javaBuild)
        configurer.configureByteBuddy()
        project.evaluate()

        when:
        aot.logRegistryClass.set("com.example.LateRegistry")
        def byteBuddy = project.extensions.getByType(ByteBuddyTaskExtension)
        def transformationArguments = byteBuddy.transformations.first().arguments

        then:
        transformationArguments.size() == 2
        transformationArguments*.value == ["com.example.LateRegistry", ""]
    }

    def "byteBuddy tracks a generated provider as a task input only in application mode"() {
        given:
        def project = ProjectBuilder.builder().withName("byte-buddy-binding-input").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        aot.mode.set(mode)
        def javaBuild = project.objects.newInstance(JavaBuildExtension)

        when:
        new AotConfigurer(project, aot, javaBuild).configureByteBuddy()
        project.evaluate()
        def task = project.tasks.getByName("byteBuddy") as ByteBuddyTask
        def providerName = task.inputs.properties.get(PrunusPluginConstants.AOT_INPUT_MODULE_BINDING_CLASS)

        then:
        if (mode == AotMode.APPLICATION) {
            assert providerName.startsWith(PrunusPluginConstants.GENERATED_AOT_PACKAGE + '.')
            assert providerName.endsWith('.' + PrunusPluginConstants.GENERATED_AOT_BINDING_IMPL_SIMPLE_NAME)
        } else {
            assert providerName == ""
        }

        where:
        mode << [AotMode.APPLICATION, AotMode.LIBRARY]
    }

    def "an explicit dependency provider in application mode leaves the module binding input and argument empty"() {
        given:
        def explicitProvider = 'sample.dependency.Binding'
        new File(tempDir, 'gradle.properties').text =
                "${PrunusPluginConstants.AOT_PROVIDER_BINDING_CLASS_PROPERTY}=${explicitProvider}\n"
        def project = ProjectBuilder.builder().withName('byte-buddy-explicit-binding').withProjectDir(tempDir).build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.mode.set(AotMode.APPLICATION)
        aot.logRegistryClass.set('sample.Registry')
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        assert project.providers.gradleProperty(PrunusPluginConstants.AOT_PROVIDER_BINDING_CLASS_PROPERTY).get() ==
                explicitProvider

        when:
        new AotConfigurer(project, aot, javaBuild).configureByteBuddy()
        project.evaluate()
        def task = project.tasks.getByName('byteBuddy') as ByteBuddyTask
        def transformationArguments = task.transformations.first().arguments

        then:
        verifyAll {
            task.inputs.properties.get(PrunusPluginConstants.AOT_INPUT_MODULE_BINDING_CLASS) == ''
            transformationArguments.size() == 2
            transformationArguments*.value == ['sample.Registry', '']
        }
    }

    def "configureByteBuddy installs the registry-aware resolver on the byteBuddy task before byte-buddy snapshots it"() {
        given:
        def project = ProjectBuilder.builder().withName("cb-incremental-resolver").build()
        project.pluginManager.apply(JavaLibraryPlugin)
        withJavaSource(project)
        def aot = project.objects.newInstance(AotExtension)
        aot.enabled.set(true)
        aot.logRegistryClass.set("sample.Registry")
        def javaBuild = project.objects.newInstance(JavaBuildExtension)

        when:
        new AotConfigurer(project, aot, javaBuild).configureByteBuddy()
        project.evaluate()

        then:
        def byteBuddyTask = project.tasks.getByName("byteBuddy") as ByteBuddyTask
        byteBuddyTask.incrementalResolver instanceof RegistryAwareIncrementalResolver
    }

    private static void withJavaSource(Project project) {
        def source = project.projectDir.toPath().resolve("src/main/java/sample/Sample.java")
        Files.createDirectories(source.parent)
        Files.writeString(source, "package sample;\npublic class Sample {}\n")
    }
}
