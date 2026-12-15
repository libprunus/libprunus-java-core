package org.libprunus.document.rendering

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.stream.Collectors
import spock.lang.Specification

class RenderingDependencyIntegrationSpec extends Specification {

    private static final List<String> HEAVY_PACKAGES = [
        'org/apache/poi',
        'org/apache/xmlbeans',
        'org/apache/commons/compress',
        'org/openxmlformats',
        'org/commonmark'
    ]

    private static Path productionClassesDirectory() {
        Paths.get(Renderings.protectionDomain.codeSource.location.toURI())
    }

    private static Map<String, String> productionClassTexts() {
        def directory = productionClassesDirectory()
        def files = Files.walk(directory).withCloseable { stream ->
            stream.filter { it.toString().endsWith('.class') }.collect(Collectors.toList())
        }
        files.collectEntries { file ->
            [(directory.relativize(file).toString()): new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)]
        }
    }

    def "keeps heavy format libraries out of the compiled lightweight rendering classes"() {
        when:
        def classTexts = productionClassTexts()
        def offences = classTexts.findAll { name, text -> HEAVY_PACKAGES.any { text.contains(it) } }.keySet()

        then:
        verifyAll {
            !classTexts.isEmpty()
            classTexts.keySet().contains('org/libprunus/document/rendering/Renderings.class')
            classTexts['org/libprunus/document/rendering/ScalarText.class'].contains('org/libprunus/json/JsonNumber')
            offences.isEmpty()
        }
    }

    def "runs the lightweight rendering entry points without any format library loaded"() {
        when:
        def resolution = Renderings.resolve(ScalarKind.MULTI_LINE_TEXT, Optional.empty())
        def number = ScalarText.number(new org.libprunus.json.JsonNumber('1e3'))

        then:
        verifyAll {
            resolution == new RenderResolution.Resolved(RenderKind.MARKDOWN)
            number == '1e3'
        }
    }
}
