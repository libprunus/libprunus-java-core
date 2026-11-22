package org.libprunus.file

import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import java.util.stream.Collectors
import spock.lang.Shared
import spock.lang.Specification

class PublicSurfaceIntegrationSpec extends Specification {
    private static final String PACKAGE_PREFIX = 'org.libprunus.file.'
    private static final List<String> ALLOWED_TYPE_PREFIXES = ['java.lang.', 'java.io.', 'java.nio.', 'java.util.', PACKAGE_PREFIX]
    private static final List<String> FORBIDDEN_TYPE_PREFIXES = ['java.sql.', 'javax.sql.']
    private static final List<Class<?>> ANCHORS = [FileContentDetector, StreamingFileContentDetector, FileContentInspection,
            FileInspectionBudget, FileInspectionBudget.Exceeded, FileInspectionInput, FileInspectionLimits,
            FileInspectionLimits.Builder, FileInspectionResult, ImageFileDetector, ImageFileDetector.Kind,
            JsonFileDetector, OfficeFileDetector, OfficeFileDetector.Kind, PdfFileDetector, TextFileDetector]

    @Shared List<Class<?>> classes = productionClasses()

    def "the walk reaches the production classes, a wrong root or a swallowed filter leaving it empty"() {
        given:
        def publicTypes = classes.findAll { publicType(it) }

        expect:
        verifyAll {
            !classes.isEmpty()
            publicTypes.containsAll(ANCHORS)
            classes.size() > publicTypes.size()
        }
    }

    def "no class holds a static field that is not final"() {
        when:
        def scanned = classes.collectMany { it.declaredFields.toList() }
        def violations = classes.collectMany { type ->
            type.declaredFields.findAll { staticMutable(it) }.collect { "${type.name}.${it.name}" as String }
        }

        then:
        scanned.any { Modifier.isStatic(it.modifiers) && Modifier.isFinal(it.modifiers) }
        violations.toSorted() == []

        and: "over a predicate that still convicts, one convicting nothing being green and worthless"
        staticMutable(MutableHolder.getDeclaredField('counter'))
        !staticMutable(MutableHolder.getDeclaredField('LIMIT'))
        !staticMutable(MutableHolder.getDeclaredField('instance'))
    }

    def "the public surface exposes only JDK types and the package's own types"() {
        when:
        def signatures = publicSignatures()
        def violations = signatures.collectMany { owner, referenced ->
            referenced.findAll { !permitted(it) }.collect { "${owner} exposes ${it}" as String }
        }

        then:
        signatures.keySet().containsAll(ANCHORS*.name)
        signatures.values().every { !it.isEmpty() }
        violations.toSorted() == []

        and: "over a predicate that still convicts"
        !permitted('java.sql.Connection')
        !permitted('com.fasterxml.jackson.core.JsonParser')
        permitted('java.nio.file.Path')
        permitted('org.libprunus.file.FileContentDetector')
    }

    private static boolean staticMutable(Field field) {
        !field.synthetic && Modifier.isStatic(field.modifiers) && !Modifier.isFinal(field.modifiers)
    }

    private static boolean publicType(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.enclosingClass) {
            if (!Modifier.isPublic(current.modifiers)) return false
        }
        true
    }

    private static boolean permitted(String typeName) {
        ALLOWED_TYPE_PREFIXES.any { typeName.startsWith(it) } && !FORBIDDEN_TYPE_PREFIXES.any { typeName.startsWith(it) }
    }

    private Map<String, Set<String>> publicSignatures() {
        classes.findAll { publicType(it) }.collectEntries { type ->
            def referenced = [] as Set<Class<?>>
            publicMembers(type).each { member ->
                switch (member) {
                    case Field:
                        referenced << member.type
                        break
                    case java.lang.reflect.Method:
                        referenced << member.returnType
                        referenced.addAll(member.parameterTypes)
                        referenced.addAll(member.exceptionTypes)
                        break
                    case java.lang.reflect.Constructor:
                        referenced.addAll(member.parameterTypes)
                        referenced.addAll(member.exceptionTypes)
                        break
                }
            }
            if (type.superclass != null) referenced << type.superclass
            referenced.addAll(type.interfaces)
            [(type.name): referenced.collect { element(it) }.findAll { !it.primitive }*.name as Set<String>]
        }
    }

    private static Class<?> element(Class<?> type) {
        type.array ? element(type.componentType) : type
    }

    private static List<java.lang.reflect.Member> publicMembers(Class<?> type) {
        def members = type.declaredFields.toList() + type.declaredMethods.toList() + type.declaredConstructors.toList()
        members.findAll { (Modifier.isPublic(it.modifiers) || Modifier.isProtected(it.modifiers)) && !it.synthetic }
    }

    private static List<Class<?>> productionClasses() {
        Path root = Path.of(FileContentDetector.protectionDomain.codeSource.location.toURI())
        assert Files.isDirectory(root)
        Files.walk(root).withCloseable { paths ->
            paths.filter { it.toString().endsWith('.class') && it.fileName.toString() != 'package-info.class' }
                    .map { root.relativize(it).toString() }
                    .map { it.substring(0, it.length() - '.class'.length()).replace('/', '.') }
                    .sorted()
                    .map { Class.forName(it, false, FileContentDetector.classLoader) }
                    .collect(Collectors.toList())
        }
    }

    private static class MutableHolder {
        static int counter
        static final int LIMIT = 1
        final Object instance = null
    }
}
