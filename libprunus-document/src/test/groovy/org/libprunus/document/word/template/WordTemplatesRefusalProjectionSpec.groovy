package org.libprunus.document.word.template

import org.libprunus.document.template.TemplateValueMismatch
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordTemplatesRefusalProjectionSpec extends Specification {
    def 'every shared mismatch has the Word refusal of the same name and no mismatch is left out'() {
        given:
        def mismatches = TemplateValueMismatch.values().toList()

        when:
        def projected = mismatches.collect { WordTemplates.refusalOf(it) }

        then:
        verifyAll {
            !mismatches.empty
            projected.size() == mismatches.size()
            projected*.name() == mismatches*.name()
            projected.toSet().size() == mismatches.size()
        }
    }

    def 'Word keeps its own reasons that no shared mismatch projects to'() {
        given:
        def projected = TemplateValueMismatch.values().collect { WordTemplates.refusalOf(it) }.toSet()

        expect:
        (WordValueRefusal.values().toList() - projected).toSet() == [
            WordValueRefusal.NODE_LIMIT, WordValueRefusal.TOO_MANY_ITEMS, WordValueRefusal.NESTING_TOO_DEEP,
            WordValueRefusal.UNSTORABLE_CHARACTER,
            WordValueRefusal.LIST_ITEM_HAS_BLOCKS, WordValueRefusal.BLOCKS_NOT_ALONE,
            WordValueRefusal.FOOTNOTES_OUTSIDE_BODY
        ].toSet()
    }
}
