package org.libprunus.document.template

import org.libprunus.document.template.syntax.TemplateValueMatching
import org.libprunus.document.template.syntax.ValuePosition
import spock.lang.Specification

class TemplateValueMismatchSpec extends Specification {
    def 'the nine reasons settle in the specified order with equal priority only for the three content shapes'() {
        given:
        def ordered = TemplateValueMismatch.values().toList().sort(false) { it.priority() }

        expect:
        verifyAll {
            TemplateValueMismatch.values().length == 9
            ordered.take(5) == [TemplateValueMismatch.STRUCTURAL_LIMIT, TemplateValueMismatch.DUPLICATE_MEMBER,
                                TemplateValueMismatch.INVALID_POSITION_FACT, TemplateValueMismatch.MISSING_VALUE,
                                TemplateValueMismatch.UNDECLARED_VALUE]
            ordered.last() == TemplateValueMismatch.VALUE_TOO_LONG
            TemplateValueMismatch.values().toList().groupBy { it.priority() }.findAll { it.value.size() > 1 }
                    .values()*.toSet() == [[TemplateValueMismatch.WRONG_KIND, TemplateValueMismatch.NULL_VALUE,
                                            TemplateValueMismatch.INVALID_INTENT].toSet()]
        }
    }

    def 'each reason that an independent component path can carry keeps its own position when reported'() {
        given:
        def position = ValuePosition.ROOT.member('batch').index(1).member(name)

        when:
        def mismatch = TemplateValueMatching.Mismatch.at(reason, position)

        then:
        verifyAll {
            mismatch.reason() == reason
            mismatch.position().get() == position
            mismatch.value() == 'batch[1].' + name
        }

        where:
        [reason, name] << [TemplateValueMismatch.values().toList(), ['details', 'a.b']].combinations()
    }
}
