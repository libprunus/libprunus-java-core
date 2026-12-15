package org.libprunus.core.plugin.aot.task

import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.AOT_PROVIDER_BINDING_CLASS_PROPERTY
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATE_AOT_BINDING_TASK
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.WHITELIST_RESOURCE_PATH
import static org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo.PLUGIN_ID

import java.nio.file.Files
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.core.log.annotation.LogRegistry
import org.libprunus.core.plugin.aot.binding.BindingIdSanitizer
import spock.lang.Specification
import spock.lang.TempDir

class GenerateAotBindingTaskIntegrationSpec extends Specification {

    private static final String BINDING_ID = "aabbcc"
    private static final String BINDING_TASK_PATH = ":" + GENERATE_AOT_BINDING_TASK
    private static final String SIBLING_JAR_TASK_PATH = ":provider:jar"
    private static final String REGISTRY_CLASS_PATH = TaskRegistryClass.name.replace('.', '/') + ".class"

    @TempDir
    File tempDir

    def "generate skips the default binding and service entry when the classes directories are empty"() {
        given:
        def outputDir = new File(tempDir, "output")
        def missingClassesDir = new File(tempDir, "missing-classes")
        def bindingId = "aabbcc"
        def task = buildTask("gen-skip-empty-classes", bindingId, "", missingClassesDir, outputDir)

        when:
        task.generate()

        then:
        !outputDir.exists()
    }

    def "Gradle removes the prior binding and service entry when the class input directory becomes empty"() {
        given:
        def classesDir = buildRegistryClassesDir()
        def bindingClass = BindingClassSelector.defaultBindingClassName(BINDING_ID)
        def generatedClass = generatedBindingClass()
        def serviceFile = generatedServiceFile()
        writeBindingProject(classesDir)
        def runner = bindingRunner([BINDING_TASK_PATH, "--no-build-cache"])
        assert runner.build().task(BINDING_TASK_PATH).outcome == TaskOutcome.SUCCESS
        assert generatedClass.isFile()
        assert serviceFile.getText("UTF-8") == bindingClass + "\n"
        assert classesDir.deleteDir()
        Files.createDirectory(classesDir.toPath())

        when:
        def result = runner.build()

        then:
        verifyAll {
            result.task(BINDING_TASK_PATH).outcome == TaskOutcome.SUCCESS
            !generatedClass.exists()
            !serviceFile.exists()
        }
    }

    def "Gradle builds the sibling classpath JAR before generating a binding #request"() {
        given:
        writeBindingProject(buildRegistryClassesDir())
        new File(tempDir, "settings.gradle").append("include 'provider'\n", "UTF-8")
        new File(tempDir, "build.gradle").append("""
project(':provider') {
    apply plugin: 'java-library'
}
def siblingJar = project(':provider').tasks.named('jar', Jar)
bindingTask.configure { task ->
    task.runtimeClasspath.from(siblingJar.flatMap { archive -> archive.archiveFile })
}
""", "UTF-8")
        def siblingSource = new File(tempDir, "provider/src/main/java/sample/SiblingNote.java")
        siblingSource.parentFile.mkdirs()
        siblingSource.setText("package sample; public final class SiblingNote {}\n", "UTF-8")
        def whitelist = new File(tempDir, "provider/src/main/resources/${WHITELIST_RESOURCE_PATH}")
        whitelist.parentFile.mkdirs()
        whitelist.setText("sample.SiblingNote\n", "UTF-8")
        def bindingClass = BindingClassSelector.defaultBindingClassName(BINDING_ID)

        when:
        def result = bindingRunner(requestedTasks + ["--no-build-cache"]).build()
        def taskPaths = result.tasks*.path

        then:
        verifyAll {
            result.task(SIBLING_JAR_TASK_PATH)?.outcome == TaskOutcome.SUCCESS
            result.task(BINDING_TASK_PATH)?.outcome == TaskOutcome.SUCCESS
            taskPaths.containsAll([SIBLING_JAR_TASK_PATH, BINDING_TASK_PATH])
            taskPaths.indexOf(SIBLING_JAR_TASK_PATH) < taskPaths.indexOf(BINDING_TASK_PATH)
            generatedBindingClass().isFile()
            generatedServiceFile().getText("UTF-8") == bindingClass + "\n"
        }

        where:
        request                        | requestedTasks
        "requested on its own"         | [BINDING_TASK_PATH]
        "requested after the sibling"  | [SIBLING_JAR_TASK_PATH, BINDING_TASK_PATH]
    }

    def "Gradle invalidates a cached binding when its runtime registry class disappears"() {
        given:
        def mainClasses = buildClassesDir("main-classes", LogRegistry)
        def runtimeClasses = buildClassesDir("runtime-classes", TaskRegistryClass)
        writeBindingProject(mainClasses)
        new File(tempDir, "settings.gradle").append("""
buildCache {
    local { directory = new File(settingsDir, 'binding-cache') }
}
""", "UTF-8")
        new File(tempDir, "build.gradle").append("""
bindingTask.configure { task ->
    task.runtimeClasspath.from(layout.projectDirectory.dir('${runtimeClasses.name}'))
}
""", "UTF-8")
        def runner = bindingRunner([BINDING_TASK_PATH, "--build-cache"])
        assert runner.build().task(BINDING_TASK_PATH).outcome == TaskOutcome.SUCCESS
        assert generatedBindingClass().isFile()
        assert generatedOutputDirectory().deleteDir()
        assert runner.build().task(BINDING_TASK_PATH).outcome == TaskOutcome.FROM_CACHE
        assert generatedBindingClass().isFile()
        assert generatedOutputDirectory().deleteDir()
        Files.delete(new File(runtimeClasses, REGISTRY_CLASS_PATH).toPath())

        when:
        def result = runner.buildAndFail()

        then:
        verifyAll {
            result.task(BINDING_TASK_PATH)?.outcome == TaskOutcome.FAILED
            result.output.contains("AOT registry class not found: " + TaskRegistryClass.name)
            !generatedBindingClass().exists()
            !generatedServiceFile().exists()
        }
    }

    def "generate writes a generated provider in the sanitized binding id package and names it in the service entry"() {
        given:
        def outputDir = new File(tempDir, "sanitized-output-${Math.abs(rawId.hashCode())}")
        def classesDir = buildRegistryClassesDir()
        def sanitizedId = BindingIdSanitizer.sanitizeForPackageSegment(rawId)
        def expectedBindingClass = "org.libprunus.aot.generated.${sanitizedId}.LogConfigBindingImpl"
        def task = buildTask("gen-${Math.abs(rawId.hashCode())}", rawId, "", classesDir, outputDir)

        when:
        task.generate()

        then:
        new File(outputDir, "org/libprunus/aot/generated/${sanitizedId}/LogConfigBindingImpl.class").exists()
        new File(outputDir, ABSTRACT_LOG_CONFIG_SERVICE_PATH).getText("UTF-8") == expectedBindingClass + "\n"

        where:
        rawId << ["  trim123  ", " 123-core-app ", "int"]
    }

    def "generate with colliding sanitized bases keeps distinct output packages for different binding ids"() {
        given:
        def leftOutput = new File(tempDir, "collision-output-left")
        def rightOutput = new File(tempDir, "collision-output-right")
        def classesDir = buildRegistryClassesDir()
        def leftBindingId = "my-variant"
        def rightBindingId = "my.variant"
        def leftSanitized = BindingIdSanitizer.sanitizeForPackageSegment(leftBindingId)
        def rightSanitized = BindingIdSanitizer.sanitizeForPackageSegment(rightBindingId)
        def leftTask = buildTask("gen-collision-left", leftBindingId, "", classesDir, leftOutput)
        def rightTask = buildTask("gen-collision-right", rightBindingId, "", classesDir, rightOutput)

        when:
        leftTask.generate()
        rightTask.generate()

        then:
        leftSanitized != rightSanitized
        new File(leftOutput, "org/libprunus/aot/generated/${leftSanitized}/LogConfigBindingImpl.class").exists()
        new File(rightOutput, "org/libprunus/aot/generated/${rightSanitized}/LogConfigBindingImpl.class").exists()
    }

    def "generate fails early when explicit binding class is not a valid Java FQCN"() {
        given:
        def outputDir = new File(tempDir, "invalid-fqcn-output")
        def classesDir = buildRegistryClassesDir()
        def task = buildTask("gen-invalid-fqcn", "aabbcc", "my-invalid-binding.Class", classesDir, outputDir)

        when:
        task.generate()

        then:
        def ex = thrown(IllegalArgumentException)
        ex.message.contains("not a valid Java FQCN")
        ex.message.contains("my-invalid-binding.Class")

        and:
        !outputDir.exists()
    }

    def "generate fails early when explicit binding class uses reserved namespace"() {
        given:
        def outputDir = new File(tempDir, "reserved-namespace-output")
        def classesDir = buildRegistryClassesDir()
        def task = buildTask("gen-reserved-namespace", "aabbcc", "java.lang.CustomBinding", classesDir, outputDir)

        when:
        task.generate()

        then:
        def ex = thrown(IllegalArgumentException)
        ex.message.contains("reserved package namespace")
        ex.message.contains("java.lang.CustomBinding")

        and:
        !outputDir.exists()
    }

    private GenerateAotBindingTask buildTask(
            String name, String bindingId, String explicitBinding, File classesDir, File outputDir) {
        def project = ProjectBuilder.builder().withName(name).build()
        def task = project.tasks.register(name, GenerateAotBindingTask, project.providers.provider { explicitBinding })
        task.configure { t ->
            t.registryClass.set(TaskRegistryClass.name)
            t.targetCompatibility.set("21")
            t.mainClassesDirs.from(classesDir)
            t.runtimeClasspath.from([])
            t.bindingId.set(bindingId)
            t.outputDirectory.set(outputDir)
        }
        task.get()
    }

    private void writeBindingProject(File classesDir) {
        new File(tempDir, "settings.gradle").setText("rootProject.name = 'binding-output-spec'\n", "UTF-8")
        new File(tempDir, "build.gradle").setText("""
plugins {
    id 'base'
    id '${PLUGIN_ID}' apply false
}

def bindingTask = tasks.register('${GENERATE_AOT_BINDING_TASK}', ${GenerateAotBindingTask.name},
        providers.gradleProperty('${AOT_PROVIDER_BINDING_CLASS_PROPERTY}'))
bindingTask.configure { task ->
    task.registryClass.set('${TaskRegistryClass.name}')
    task.targetCompatibility.set('21')
    task.mainClassesDirs.from(layout.projectDirectory.dir('${classesDir.name}'))
    task.bindingId.set('${BINDING_ID}')
    task.outputDirectory.set(layout.buildDirectory.dir('binding'))
}
""", "UTF-8")
    }

    private GradleRunner bindingRunner(List<String> arguments) {
        GradleRunner.create()
                .withProjectDir(tempDir)
                .withPluginClasspath()
                .withDebug(true)
                .withArguments(["--offline", "--no-parallel"] + arguments)
    }

    private File generatedOutputDirectory() {
        new File(tempDir, "build/binding")
    }

    private File generatedBindingClass() {
        def bindingClass = BindingClassSelector.defaultBindingClassName(BINDING_ID)
        new File(generatedOutputDirectory(), bindingClass.replace('.', '/') + ".class")
    }

    private File generatedServiceFile() {
        new File(generatedOutputDirectory(), ABSTRACT_LOG_CONFIG_SERVICE_PATH)
    }

    private File buildRegistryClassesDir() {
        buildClassesDir("registry-classes", TaskRegistryClass, LogRegistry)
    }

    private File buildClassesDir(String name, Class<?>... classes) {
        def dir = new File(tempDir, name)
        dir.mkdirs()
        classes.each { clazz ->
            def resourcePath = clazz.name.replace('.', '/') + '.class'
            def target = new File(dir, resourcePath)
            target.parentFile.mkdirs()
            clazz.classLoader.getResourceAsStream(resourcePath).withCloseable { stream ->
                Files.copy(stream, target.toPath())
            }
        }
        dir
    }

    @LogRegistry
    static class TaskRegistryClass {}
}
