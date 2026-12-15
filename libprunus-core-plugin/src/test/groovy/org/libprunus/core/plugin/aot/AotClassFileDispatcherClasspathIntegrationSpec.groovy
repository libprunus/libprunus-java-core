package org.libprunus.core.plugin.aot

import net.bytebuddy.dynamic.ClassFileLocator
import spock.lang.Specification
import spock.lang.TempDir

class AotClassFileDispatcherClasspathIntegrationSpec extends Specification {

    @TempDir
    File tempDir

    def "constructor deduplicates repeated classpath entries and preserves order"() {
        given:
        def classesDir = new File(tempDir, "classes")
        def first = new File(tempDir, "libs/first")
        def second = new File(tempDir, "libs/second")
        classesDir.mkdirs()
        first.mkdirs()
        second.mkdirs()

        when:
        def dispatcher = new AotClassFileDispatcher("", classesDir, [first, first, classesDir, second, first] as File[], "")

        then:
        dispatcher.@plugins == []
        extractCompoundLocators(dispatcher.@pluginClassFileLocator) == [classesDir, first, second]

        cleanup:
        dispatcher.close()
    }

    private static List<File> extractCompoundLocators(ClassFileLocator.Compound locator) {
        locator.@classFileLocators.collect { it.@folder }
    }
}
