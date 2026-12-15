package org.libprunus.document.word.template

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.fixture.ValueKind
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.IllegalCharacters
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.PartValues
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordTemplatesCharactersIntegrationSpec extends Specification {

    def 'a value holding a character Word cannot store is returned as unstorable naming the field and nothing is written'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        TemplateValues values = kind.add(TemplateValues.builder(), 'note', "good ${IllegalCharacters.character(illegal)} code".toString()).build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.UNSTORABLE_CHARACTER, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        [kind, illegal] << [ValueKind.values().toList(), IllegalCharacters.ILLEGAL].combinations()
    }

    def 'an unstorable character in a part item is named by item and field'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{label}}')
                .paragraph('{{/group}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('group', [PartValues.item('ok'), PartValues.item("bad ${IllegalCharacters.character(IllegalCharacters.ILLEGAL[0])}".toString())])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.UNSTORABLE_CHARACTER, ValuePosition.ROOT.member('group').index(1).member('label'))
            run.bytes.length == 0
        }
    }

    def 'tab line feed and carriage return in a text value are accepted'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().text('note', 'a\tb\nc\rd').build())

        then:
        WordReadback.of(run.bytes).bodyTexts() == ['a\tb\nc\nd']
    }

    def 'a tab and a surrogate pair in a text or markdown value are accepted'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        String emoji = '😀'

        when:
        FillRun run = FillRun.of(template, kind.add(TemplateValues.builder(), 'note', "good\t${emoji} code".toString()).build())

        then:
        WordReadback.of(run.bytes).bodyTexts() == ["good\t${emoji} code".toString()]

        where:
        kind << ValueKind.values().toList()
    }
}
