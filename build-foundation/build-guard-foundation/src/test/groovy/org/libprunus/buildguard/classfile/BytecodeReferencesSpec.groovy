package org.libprunus.buildguard.classfile

import java.lang.classfile.ClassFile
import org.libprunus.buildguard.classfile.fixture.AttributedSites
import org.libprunus.buildguard.source.Symbol
import org.libprunus.buildguard.source.SymbolKind
import spock.lang.Specification

class BytecodeReferencesSpec extends Specification {
    private static final String OWNER = AttributedSites.name

    def 'compiled #type keeps generic, annotation and instruction references at their exact declaring site'() {
        given:
        def file = '/' + type.name.replace('.', '/') + '.class'
        def model = type.getResourceAsStream(file).withCloseable { ClassFile.of().parse(it.readAllBytes()) }

        when:
        def references = BytecodeReferences.read(model).references()

        then:
        def actual = references.findAll { it.target().kind() == SymbolKind.TYPE && it.target().canonicalKey().startsWith(OWNER + '$') }
        verifyAll {
            !actual.isEmpty()
            actual.size() == expected.values().sum { it.size() }
            def bySite = actual.groupBy { it.site().canonicalKey().substring(type.name.length()) }
            bySite.collectEntries { site, entries ->
                [(site): entries.collect { it.target().canonicalKey().substring(OWNER.length() + 1) }.toSet()]
            } == expected.collectEntries { site, names -> [(site): names.toSet()] }
            actual.every { it.site() == new Symbol(it.site().canonicalKey().contains('#') ? SymbolKind.MEMBER : SymbolKind.TYPE,
                it.site().canonicalKey()) }
        }

        where:
        type                            || expected
        AttributedSites                 || [ '': ['ClassBound', 'InterfaceBound', 'InterfaceArgument', 'Live', 'ClassLiteral', 'Mode', 'Nested', 'NestedLiteral', 'ClassOnly', 'ClassDeclaration'],
                                             '#fieldLjava/util/List;': ['FieldArgument', 'LiveType', 'TypeUse', 'ClassType', 'ClassTypeUse'],
                                             '#transform(Ljava/util/List;)Ljava/util/List;': ['MethodBound', 'ResultArgument', 'MethodArgument', 'DeclaredFailure', 'LiveParameter', 'LiveParameterArgument', 'ClassParameter', 'ClassParameterArgument'],
                                             '#allocate(Ljava/lang/Object;)[[Ljava/lang/Object;': ['CastTarget', 'Allocation', 'CaughtFailure'] ]
        AttributedSites.DefaultBinding  || ['#value()Ljava/lang/Class;': ['DefaultLiteral']]
        AttributedSites.Variant         || [ '': ['Selected'] ]
    }
}
