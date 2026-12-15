package org.libprunus.document.rendering

import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import spock.lang.Specification

class RenderingPublishedConsumerIntegrationSpec extends Specification {

    private static final List<String> HEAVY_ARTIFACT_PATTERNS = [
        'poi', 'xmlbeans', 'commons-compress', 'commonmark'
    ]

    private static final Set<String> DECLARED_RUNTIME_CLOSURE = [
        'org.libprunus:libprunus-document-rendering',
        'org.libprunus:libprunus-json',
        'org.libprunus:libprunus-core',
        'org.slf4j:slf4j-api',
        'tools.jackson.core:jackson-core',
        'org.jspecify:jspecify'
    ].toSet()

    private static final Set<String> DECLARED_POM_DEPENDENCIES = [
        'org.libprunus:libprunus-json',
        'org.jspecify:jspecify'
    ].toSet()

    private static String requiredProperty(String name) {
        def value = System.getProperty(name)
        assert value != null && !value.isBlank(): "system property ${name} is not provided by the test task"
        value
    }

    private static Set<String> heavyModules(Collection<String> modules) {
        modules.findAll { module -> HEAVY_ARTIFACT_PATTERNS.any { module.contains(it) } }.toSet()
    }

    private static String modulePrefix(String group, String artifact) {
        group + ':' + artifact
    }

    private static Set<String> readModules(Path file) {
        Files.readAllLines(file).collect { it.trim() }.findAll { !it.isEmpty() }.toSet()
    }

    private static Set<String> pomRuntimeDependencies(Path pom) {
        def document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom.toFile())
        def dependencies = document.getElementsByTagName('dependency')
        (0..<dependencies.length).collect { dependencies.item(it) }.findResults { node ->
            def fields = [:]
            def children = node.childNodes
            (0..<children.length).each { index ->
                def child = children.item(index)
                if (child.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                    fields[child.nodeName] = child.textContent.trim()
                }
            }
            def scope = fields.getOrDefault('scope', 'compile')
            scope in ['compile', 'runtime'] ? modulePrefix(fields.groupId, fields.artifactId) : null
        }.toSet()
    }

    def "selects exactly the declared runtime closure through the runtime variant a consumer resolves"() {
        given:
        def modulesFile = Path.of(requiredProperty('rendering.consumerRuntimeModules'))

        when:
        def resolved = readModules(modulesFile)

        then:
        verifyAll {
            Files.isRegularFile(modulesFile)
            !resolved.isEmpty()
            resolved.size() == DECLARED_RUNTIME_CLOSURE.size()
            resolved == DECLARED_RUNTIME_CLOSURE
            heavyModules(resolved).isEmpty()
        }
    }

    def "declares exactly the lightweight dependencies in the published Maven descriptor"() {
        given:
        def pom = Path.of(requiredProperty('rendering.publishedPom'))

        when:
        def declared = pomRuntimeDependencies(pom)

        then:
        verifyAll {
            Files.isRegularFile(pom)
            !declared.isEmpty()
            declared.size() == DECLARED_POM_DEPENDENCIES.size()
            declared == DECLARED_POM_DEPENDENCIES
            heavyModules(declared).isEmpty()
        }
    }
}
