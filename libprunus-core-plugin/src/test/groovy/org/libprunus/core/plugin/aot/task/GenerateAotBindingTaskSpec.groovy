package org.libprunus.core.plugin.aot.task

import groovy.io.FileType
import org.gradle.testfixtures.ProjectBuilder
import org.libprunus.core.log.annotation.LogRegistry
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import spock.lang.Specification
import spock.lang.TempDir

class GenerateAotBindingTaskSpec extends Specification {

    @TempDir
    File tempDir

    def "generate with explicit binding retains only its service provider entry in an existing output directory"() {
        given:
        def outputDir = new File(tempDir, "output")
        def staleOutput = new File(outputDir, "unused/Output.class")
        staleOutput.parentFile.mkdirs()
        staleOutput.bytes = new byte[0]
        def classesDir = new File(tempDir, "classes")
        def dummyClass = new File(classesDir, "Dummy.class")
        classesDir.mkdirs()
        dummyClass.bytes = new byte[0]

        def bindingId = "aabbcc"
        def explicitClass = "org.example.MyCustomBinding"
        def task = buildTask("gen-explicit", bindingId, explicitClass, classesDir, outputDir)

        when:
        task.generate()

        then:
        def servicePath = PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH
        def files = generatedFiles(outputDir)
        files.size() == 1
        files == [servicePath]
        !staleOutput.parentFile.exists()
        new File(outputDir, servicePath).getText("UTF-8") == explicitClass + "\n"
    }

    def "generate with explicit binding class skips runtime classpath aggregation"() {
        given:
        def outputDir = new File(tempDir, "output-explicit-skip")
        def classesDir = new File(tempDir, "classes-explicit-skip")
        classesDir.mkdirs()
        new File(classesDir, "Dummy.class").bytes = new byte[0]
        def runtimeJar = new File(tempDir, "should-not-be-opened.jar")
        runtimeJar.bytes = "not a zip".bytes
        def bindingId = "aabbcc"
        def explicitClass = "org.example.MyCustomBinding"
        def task = buildTask("gen-explicit-skip", bindingId, explicitClass, classesDir, outputDir)
        task.runtimeClasspath.from(runtimeJar)

        when:
        task.generate()

        then:
        noExceptionThrown()

        and:
        new File(outputDir, PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH).exists()
        def defaultBindingName = BindingClassSelector.defaultBindingClassName(bindingId)
        !new File(outputDir, defaultBindingName.replace('.', '/') + ".class").exists()
    }

    def "generate with default binding writes only the binding class and its service provider entry"() {
        given:
        def outputDir = new File(tempDir, "output")
        def classesDir = buildRegistryClassesDir()

        def bindingId = "ddeeff"
        def task = buildTask("gen-default", bindingId, "", classesDir, outputDir)

        when:
        task.generate()

        then:
        def defaultBindingName = BindingClassSelector.defaultBindingClassName(bindingId)
        def servicePath = PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH
        def files = generatedFiles(outputDir)
        def expectedFiles = [servicePath, defaultBindingName.replace('.', '/') + ".class"]
        assert !expectedFiles.empty
        files.size() == expectedFiles.size()
        files.toSet() == expectedFiles.toSet()
        new File(outputDir, servicePath).getText("UTF-8") == defaultBindingName + "\n"
    }

    private static List<String> generatedFiles(File outputDir) {
        List<String> files = []
        outputDir.eachFileRecurse(FileType.FILES) { entry ->
            files.add(outputDir.toPath().relativize(entry.toPath()).toString().replace(File.separator, "/"))
        }
        files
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

    private File buildRegistryClassesDir() {
        def dir = new File(tempDir, "registry-classes")
        dir.mkdirs()
        [TaskRegistryClass, LogRegistry].each { clazz ->
            def resourcePath = clazz.name.replace('.', '/') + '.class'
            def bytes = clazz.classLoader.getResourceAsStream(resourcePath).bytes
            def target = new File(dir, resourcePath)
            target.parentFile.mkdirs()
            target.bytes = bytes
        }
        dir
    }

    @LogRegistry
    static class TaskRegistryClass {}
}
