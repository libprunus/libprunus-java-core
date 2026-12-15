package org.libprunus.document.word.template

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.PageKind
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.structure.fixture.PagePlacement
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordTemplatesFootnoteStoriesIntegrationSpec extends Specification {
    private static final String WITH_FOOTNOTE = 'Alpha[^1].\n\n[^1]: First note.'

    private static byte[] templateWith(PagePlacement placement, PageKind kind) {
        WordTemplateBuilder builder = WordTemplateBuilder.template().paragraph('Body')
        placement.add(builder, 1, kind, '{{note}}')
        builder.build()
    }

    def 'a value with a footnote in a header or footer is returned as footnotes outside the body naming the field and nothing is written'() {
        when:
        FillRun run = FillRun.of(templateWith(placement, kind), TemplateValues.builder().markdown('note', WITH_FOOTNOTE).build())

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.FOOTNOTES_OUTSIDE_BODY, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }

        where:
        [placement, kind] << [PagePlacement.values().toList(), PageKind.values().toList()].combinations()
    }

    def 'one value placed in the body and in a header is refused as a whole when it holds a footnote'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').header('{{note}}').build()

        when:
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', WITH_FOOTNOTE).build())

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.FOOTNOTES_OUTSIDE_BODY, ValuePosition.ROOT.member('note'))
            run.bytes.length == 0
        }
    }

    def 'a value with no footnote reference is filled in a header or footer and makes no footnotes part'() {
        when:
        FillRun run = FillRun.of(templateWith(placement, PageKind.DEFAULT), TemplateValues.builder().markdown('note', markdown).build())

        then:
        WordReadback result = run.readback()
        verifyAll {
            run.result instanceof WordFill.Filled
            placement.texts(result) == [[expectedText]]
            !OutputPackage.entryNames(run.bytes).contains('word/footnotes.xml')
        }

        where:
        placement             | markdown          || expectedText
        PagePlacement.HEADER  | 'plain *text*'    || 'plain text'
        PagePlacement.FOOTER  | 'plain *text*'    || 'plain text'
        PagePlacement.HEADER  | 'Alpha[^missing]' || 'Alpha[^missing]'
        PagePlacement.FOOTER  | 'Alpha[^missing]' || 'Alpha[^missing]'
    }

    def 'the items of a repeated part each keep their own footnotes in order even when their labels are the same'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#section}}')
                .paragraph('{{note}}')
                .paragraph('{{/section}}')
                .build()
        TemplateValues values = TemplateValues.builder()
                .part('section', [
                    TemplateValues.builder().markdown('note', 'One[^1]\n\n[^1]: First.').build(),
                    TemplateValues.builder().markdown('note', 'Two[^1]\n\n[^1]: Second.').build()
                ])
                .build()

        when:
        FillRun run = FillRun.of(template, values)

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['One', 'Two']
            OutputPackage.referencedFootnotes(run.bytes) == ['First.', 'Second.']
            !OutputPackage.allText(run.bytes).contains('[^')
        }
    }
}
