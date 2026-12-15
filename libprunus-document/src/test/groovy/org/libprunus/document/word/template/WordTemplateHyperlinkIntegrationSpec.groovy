package org.libprunus.document.word.template

import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.LinkTarget
import spock.lang.Specification

class WordTemplateHyperlinkIntegrationSpec extends Specification {
    private static final String TEMPLATE_TARGET = 'https://example.com/p'

    private static byte[] template(LinkTarget target) {
        target.paragraph(WordTemplateBuilder.template().paragraph('Intro'), 'Pre ', '{{note}}', ' post').build()
    }

    private static byte[] fill(byte[] template, String markdown) {
        FillRun run = FillRun.of(template, TemplateValues.builder().markdown('note', markdown).build())
        assert run.result instanceof WordFill.Filled
        run.bytes
    }

    private static List<String> hyperlinkTargets(byte[] docx) {
        OutputPackage.relationshipsOfType(docx, BaseTemplates.HYPERLINK_RELATIONSHIP)*.target
    }

    def 'markdown emphasis inserted into a template link stays inside the link with its format and leaves the adjoining text outside'() {
        given:
        byte[] input = template(target)

        when:
        byte[] output = fill(input, '*em* plain')

        then:
        def links = OutputPackage.hyperlinks(output)
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Intro', 'Pre em plain post']
            links*.text == ['em plain']
            links*.italicText == ['em']
            links*.target == expectedLinkTargets
            links*.anchor == expectedAnchors
            hyperlinkTargets(output) == expectedTargets
            hyperlinkTargets(output) == hyperlinkTargets(input)
        }

        where:
        target                  || expectedTargets   | expectedLinkTargets | expectedAnchors
        LinkTarget.RELATIONSHIP || [TEMPLATE_TARGET] | [TEMPLATE_TARGET]   | ['']
        LinkTarget.ANCHOR       || []                | [null]              | ['section']
    }

    def 'an inserted link that replaces the whole template link takes its own relationship and releases the template one'() {
        given:
        byte[] input = template(target)

        when:
        byte[] output = fill(input, '[only](https://example.org/in)')

        then:
        def links = OutputPackage.hyperlinks(output)
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Intro', 'Pre only post']
            links*.text == ['only']
            links*.target == ['https://example.org/in']
            links*.anchor == ['']
            hyperlinkTargets(output) == ['https://example.org/in']
            !hyperlinkTargets(output).contains(TEMPLATE_TARGET)
            !OutputPackage.documentXml(output).contains('section')
        }

        where:
        target << LinkTarget.values().toList()
    }

    def 'the template relationship stays while another link of the part still uses it'() {
        given:
        def builder = WordTemplateBuilder.template().hyperlinkParagraph('Pre ', '{{note}}', ' post')
        def document = builder.document
        def outer = document.paragraphs[0].CTP.hyperlinkList.first()
        def untouched = document.createParagraph().CTP.addNewHyperlink()
        untouched.id = outer.id
        untouched.addNewR().addNewT().stringValue = 'untouched'

        when:
        byte[] output = fill(builder.build(), '[only](https://example.org/in)')

        then:
        def links = OutputPackage.hyperlinks(output)
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Pre only post', 'untouched']
            links*.text == ['only', 'untouched']
            links*.target == ['https://example.org/in', TEMPLATE_TARGET]
            hyperlinkTargets(output).toSet() == ['https://example.org/in', TEMPLATE_TARGET].toSet()
        }
    }

    def 'an inserted link with an admitted destination is kept and one with a refused destination is left as plain text without a relationship'() {
        when:
        byte[] output = fill(template(LinkTarget.RELATIONSHIP), "[word](${destination})".toString())

        then:
        def links = OutputPackage.hyperlinks(output)
        verifyAll {
            WordReadback.of(output).bodyTexts() == ['Intro', 'Pre word post']
            links*.text == (admitted ? ['word'] : [])
            links*.target == (admitted ? [destination] : [])
            hyperlinkTargets(output) == (admitted ? [destination] : [])
            !hyperlinkTargets(output).contains(TEMPLATE_TARGET)
        }

        where:
        destination                    || admitted
        'https://example.org/in'       || true
        'mailto:someone@example.org'   || true
        'javascript:alert(1)'          || false
        'data:text/plain,x'            || false
        'ftp://example.org/file'       || false
    }
}
