package org.libprunus.document.markdown

import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.reflect.Modifier
import java.net.JarURLConnection
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification

class MarkdownInternalSpec extends Specification {
    private static final String PACKAGE_PATH = 'org/libprunus/document/markdown/'
    private static final String MARKER_DESCRIPTOR =
            'Lorg/libprunus/document/markdown/MarkdownInternal;'

    private static Map<String, byte[]> compiledPackageClasses() {
        URL anchor = MarkdownTree.class.getResource('MarkdownTree.class')
        Map<String, byte[]> classes = [:]

        if (anchor.protocol == 'file') {
            Path directory = Path.of(anchor.toURI()).parent
            def entries = Files.list(directory)
            try {
                entries.filter { Path path ->
                    path.fileName.toString().endsWith('.class')
                }.forEach { Path path ->
                    classes[path.fileName.toString()] = Files.readAllBytes(path)
                }
            } finally {
                entries.close()
            }
        } else if (anchor.protocol == 'jar') {
            JarURLConnection connection = (JarURLConnection) anchor.openConnection()
            def jar = connection.jarFile
            def entries = jar.entries()
            while (entries.hasMoreElements()) {
                def entry = entries.nextElement()
                if (entry.name.startsWith(PACKAGE_PATH)
                        && entry.name.endsWith('.class')
                        && !entry.name.substring(PACKAGE_PATH.length()).contains('/')) {
                    jar.getInputStream(entry).withCloseable { stream ->
                        classes[entry.name.substring(PACKAGE_PATH.length())] = stream.readAllBytes()
                    }
                }
            }
        } else {
            throw new IllegalStateException("Unsupported class resource protocol: ${anchor.protocol}")
        }
        classes
    }

    private static String className(model) {
        String internalName = model.thisClass().name().stringValue()
        internalName.substring(internalName.lastIndexOf('/') + 1)
    }

    private static List markerAnnotations(element) {
        def attribute = element.findAttribute(Attributes.runtimeInvisibleAnnotations()).orElse(null)
        attribute == null
                ? []
                : attribute.annotations().findAll {
                    it.className().stringValue() == MARKER_DESCRIPTOR
                }
    }

    private static boolean wordOnly(method) {
        markerAnnotations(method).any { annotation ->
            annotation.elements().any { element ->
                element.name().stringValue() == 'wordOnly'
                        && element.value().booleanValue()
            }
        }
    }

    def 'marks cross package Markdown entry points and restricts the Word budget factory and raw tree accessors to Word'() {
        given:
        Map<String, byte[]> classBytes = compiledPackageClasses()
        List models = classBytes.values().collect { ClassFile.of().parse(it) }
        List publicTopLevel = models.findAll { model ->
            !className(model).contains('$')
                    && Modifier.isPublic(model.flags().flagsMask())
        }
        List markedTopLevel = publicTopLevel.findAll { model ->
            !markerAnnotations(model).isEmpty()
        }
        Set ownerNames = ['MarkdownInsertions', 'MarkdownProjection', 'MarkdownSource'] as Set
        Map planningEntries = models.findAll { model ->
            ownerNames.contains(className(model))
        }.collectEntries { model -> [(className(model)): model] }
        List nested = models.findAll { model ->
            String name = className(model)
            name.contains('$') && ownerNames.contains(name.substring(0, name.indexOf('$')))
                    && Modifier.isPublic(model.flags().flagsMask())
        }
        def at = models.find { model -> className(model) == 'MarkdownInsertions$At' }

        when:
        List<String> wordOnlyMethods = models.collectMany { model ->
            model.methods().findAll { method -> wordOnly(method) }.collect { method ->
                className(model) + '.' + method.methodName().stringValue()
            }
        }.sort()
        Map<String, Map<String, List<String>>> publicMethods = planningEntries.collectEntries { name, model ->
            def methods = model.methods().findAll { Modifier.isPublic(it.flags().flagsMask()) }
                    .groupBy { it.methodName().stringValue() }
                    .collectEntries { methodName, overloads ->
                        [(methodName): overloads.collect { it.methodType().stringValue() }.sort()]
                    }
            [(name): methods]
        }

        then:
        verifyAll {
            !publicTopLevel.isEmpty()
            !markedTopLevel.isEmpty()
            publicTopLevel.size() == markedTopLevel.size()
            publicTopLevel.collect { className(it) }.sort() ==
                    markedTopLevel.collect { className(it) }.sort()
            publicMethods.MarkdownInsertions == [
                locate: ['(L' + PACKAGE_PATH + 'MarkdownTree;Ljava/util/List;)L' + PACKAGE_PATH + 'MarkdownInsertions$Result;']
            ]
            publicMethods.MarkdownProjection == [
                project: ['(L' + PACKAGE_PATH + 'MarkdownProjection$Request;)L' + PACKAGE_PATH + 'MarkdownProjection$Result;']
            ]
            publicMethods.MarkdownSource == [
                compose: ['(L' + PACKAGE_PATH + 'MarkdownSource$Plan;Ljava/util/List;L' + PACKAGE_PATH +
                        'MarkdownSource$SectionAllowance;)L' + PACKAGE_PATH + 'MarkdownSource$Composition;'],
                detach: ['(L' + PACKAGE_PATH + 'MarkdownSource$Plan;L' + PACKAGE_PATH +
                        'MarkdownSource$SectionAllowance;)L' + PACKAGE_PATH + 'MarkdownSource$Detachment;'],
                append: ['(L' + PACKAGE_PATH + 'MarkdownSource$Plan;Ljava/util/function/Consumer;)V'],
                plan: ['(L' + PACKAGE_PATH + 'MarkdownTree;Ljava/util/List;L' + PACKAGE_PATH +
                        'MarkdownSource$SectionAllowance;)L' + PACKAGE_PATH + 'MarkdownSource$Result;'],
                planBlocks: ['(Ljava/util/List;L' + PACKAGE_PATH +
                        'MarkdownSource$SectionAllowance;)L' + PACKAGE_PATH + 'MarkdownSource$Result;']
            ]
            nested.collect { className(it) }.sort() == [
                'MarkdownInsertions$At', 'MarkdownInsertions$Position', 'MarkdownInsertions$Result',
                'MarkdownInsertions$Result$Located', 'MarkdownInsertions$Result$Misplaced',
                'MarkdownInsertions$Slot', 'MarkdownInsertions$Slot$Builder',
                'MarkdownProjection$Request', 'MarkdownProjection$Link', 'MarkdownProjection$Result',
                'MarkdownProjection$Result$Projected', 'MarkdownProjection$Result$Limited', 'MarkdownProjection$Result$Refused',
                'MarkdownSource$Composition', 'MarkdownSource$Composition$Ready', 'MarkdownSource$Composition$Limited',
                'MarkdownSource$Composition$Cancelled', 'MarkdownSource$Detachment', 'MarkdownSource$Detachment$Detached',
                'MarkdownSource$Detachment$Limited', 'MarkdownSource$Detachment$Cancelled',
                'MarkdownSource$PlacedSection', 'MarkdownSource$Section',
                'MarkdownSource$BlockInput', 'MarkdownSource$BlockInput$Literal', 'MarkdownSource$BlockInput$Parsed',
                'MarkdownSource$Insertion', 'MarkdownSource$Insertion$Markdown', 'MarkdownSource$Insertion$Text',
                'MarkdownSource$Plan', 'MarkdownSource$Result', 'MarkdownSource$Result$Cancelled',
                'MarkdownSource$Result$Limited', 'MarkdownSource$Result$Misplaced', 'MarkdownSource$Result$Ready',
                'MarkdownSource$Result$TemplateMisplaced',
                'MarkdownSource$SectionAllowance', 'MarkdownSource$SectionBound', 'MarkdownSource$SectionCost',
                'MarkdownSource$SectionCounter', 'MarkdownSource$SectionLimit'
            ].sort()
            !markerAnnotations(at).isEmpty()
            at.methods().findAll { Modifier.isPublic(it.flags().flagsMask()) }
                    .collect { it.methodName().stringValue() }.sort() == ['ordinal', 'position']
            at.methods().findAll { it.flags().flagsMask() == 0 }
                    .collect { it.methodName().stringValue() }.sort() == ['endExclusive', 'start', 'template']
            wordOnlyMethods == [
                'MarkdownBudget.forWord',
                'MarkdownTree.referencedDefinitions',
                'MarkdownTree.root'
            ]
        }
    }
}
