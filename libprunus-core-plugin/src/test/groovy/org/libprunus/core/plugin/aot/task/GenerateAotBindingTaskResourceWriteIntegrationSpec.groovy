package org.libprunus.core.plugin.aot.task

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import spock.lang.Specification
import spock.lang.TempDir

class GenerateAotBindingTaskResourceWriteIntegrationSpec extends Specification {

    @TempDir
    Path outputDir

    def "writeServiceProviderFile writes the binary name followed by a newline"() {
        given:
        Path spiFile = outputDir.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH)

        when:
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, bindingClass)

        then:
        Files.readString(spiFile) == bindingClass + "\n"

        where:
        bindingClass << ["com.example.Binding", "com.example.deeply.nested.Binding"]
    }

    def "writeServiceProviderFile preserves provider bytes when the binary name is unchanged"() {
        given:
        Path spiFile = outputDir.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH)
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, bindingClass)
        def original = Files.readAllBytes(spiFile)

        when:
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, bindingClass)
        def after = Files.readAllBytes(spiFile)

        then:
        original.length > 0
        after.length == original.length
        after == original

        where:
        bindingClass << ["com.example.Binding", "com.example.deeply.nested.Binding"]
    }

    def "writeServiceProviderFile preserves mtime when the binary name is unchanged"() {
        given:
        def bindingClass = "com.example.Binding"
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, bindingClass)
        Path spiFile = outputDir.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH)
        def pastMtime = FileTime.fromMillis(0L)
        Files.setLastModifiedTime(spiFile, pastMtime)

        when:
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, bindingClass)

        then:
        Files.getLastModifiedTime(spiFile) == pastMtime
        Files.readString(spiFile) == bindingClass + "\n"
    }

    def "writeServiceProviderFile replaces the entry when the binary name changes"() {
        given:
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, "com.example.OldBinding")
        Path spiFile = outputDir.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH)
        def pastMtime = FileTime.fromMillis(0L)
        Files.setLastModifiedTime(spiFile, pastMtime)

        when:
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, "com.example.NewBinding")

        then:
        Files.getLastModifiedTime(spiFile) != pastMtime
        Files.readString(spiFile) == "com.example.NewBinding\n"
    }

    def "writeServiceProviderFile leaves no temporary files next to the entry"() {
        given:
        def bindingClass = "com.example.Binding"

        when:
        GenerateAotBindingTask.writeServiceProviderFile(outputDir, bindingClass)

        then:
        Path directory = outputDir.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH).parent
        listTmpFiles(directory).isEmpty()
    }

    private static List<Path> listTmpFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return []
        }
        Files.list(dir).withCloseable { stream ->
            stream.collect().findAll { it.fileName.toString().endsWith(".tmp") }
        }
    }
}
