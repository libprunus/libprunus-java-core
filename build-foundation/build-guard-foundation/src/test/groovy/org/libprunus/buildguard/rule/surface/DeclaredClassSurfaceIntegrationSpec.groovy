package org.libprunus.buildguard.rule.surface

import com.tngtech.archunit.core.importer.ClassFileImporter
import org.libprunus.buildguard.rule.surface.fixture.CompiledSurface.Accepted
import org.libprunus.buildguard.rule.surface.fixture.CompiledSurface.Refused
import org.libprunus.buildguard.rule.surface.fixture.GuardSettlement
import org.libprunus.buildguard.source.ClassSurface
import spock.lang.Specification

class DeclaredClassSurfaceIntegrationSpec extends Specification {
    def 'compiled release contracts report exactly the declaring symbol of the inadmissible signature or field'() {
        given:
        def classes = new ClassFileImporter().importClasses(Accepted, Refused)
        def tables = [(rule): settings]

        when:
        def findings = GuardSettlement.findings(rule, [(ClassSurface.CLASSES): classes], tables)

        then:
        findings*.symbol()*.canonicalKey() == expected

        where:
        rule                      | settings                                                                                            || expected
        'production-static-state' | [types: [Accepted.name]]                                                                            || []
        'production-static-state' | [types: [Refused.name]]                                                                             || [Refused.name + '#countI']
        'json-entry-visibility'   | [types: [(Accepted.name): [finalType: true, constructorVisibility: 'PRIVATE']]]                      || []
        'json-entry-visibility'   | [types: [(Refused.name): [finalType: true, constructorVisibility: 'PRIVATE']]]                       || [Refused.name + '#<init>()V']
        'array-signature-boundary'| [types: [Accepted.name], characterArrayMembers: [Accepted.name + '#characters()[C']]                 || []
        'array-signature-boundary'| [types: [Accepted.name], characterArrayMembers: []]                                                  || [Accepted.name + '#characters()[C']
        'array-signature-boundary'| [types: [Refused.name], characterArrayMembers: []]                                                   || [Refused.name + '#bytes()[[B']
    }
}
