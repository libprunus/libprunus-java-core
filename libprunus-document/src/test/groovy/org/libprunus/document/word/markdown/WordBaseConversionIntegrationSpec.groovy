package org.libprunus.document.word.markdown

import static org.libprunus.document.word.fixture.OpenedDocuments.WORD_NAMESPACE

import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordRejection
import org.libprunus.document.word.markdown.content.WordMarkdownConversion
import spock.lang.Specification

class WordBaseConversionIntegrationSpec extends Specification {
    def 'conversion preserves the base and appends a clickable link and visible image alternative'() {
        given:
        byte[] base = WordTemplateBuilder.template().paragraph('Opening').build()
        def output = new ByteArrayOutputStream()

        when:
        def result = WordMarkdownConversion.convert(new ByteArrayInputStream(base), '[Next](next) ![map](map.png)', WordLimitsBuilder.limits(), output)

        then:
        byte[] bytes = output.toByteArray()
        verifyAll {
            result == new WordMarkdownConversion.BaseConversion.Outcome(new WordConversion.Converted())
            WordReadback.of(bytes).bodyTexts() == ['Opening', 'Next map']
            OutputPackage.hyperlinks(bytes)*.target == ['next']
            OutputPackage.relationshipsOfType(bytes, 'http://schemas.openxmlformats.org/officeDocument/2006/relationships/image').isEmpty()
        }
    }

    def 'adjacent code blocks and nested quotes have separate paired ranges before the final section properties'() {
        given:
        byte[] base = OpenedDocuments.open(WordTemplateBuilder.template().paragraph('Opening').build()).withCloseable { document ->
            def original = document.paragraphs.first().CTP
            def reserved = original.addNewBookmarkStart()
            reserved.setId(1G)
            reserved.setName('_PrunusQuote1')
            original.addNewBookmarkEnd().setId(1G)
            if (!document.document.body.isSetSectPr()) document.document.body.addNewSectPr()
            OpenedDocuments.write(document)
        }
        def output = new ByteArrayOutputStream()
        String markdown = '> first\n>\n> > second\n\n~~~\nline one\nline two\n~~~\n\n~~~\nline three\n~~~'

        when:
        def result = WordMarkdownConversion.convert(new ByteArrayInputStream(base), markdown, WordLimitsBuilder.limits(), output)

        then:
        def xml = OutputPackage.parse(OutputPackage.entryBytes(output.toByteArray(), 'word/document.xml'))
        def starts = xml.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkStart')
        def ends = xml.getElementsByTagNameNS(WORD_NAMESPACE, 'bookmarkEnd')
        def ids = (0..<starts.length).collect { starts.item(it).getAttributeNS(WORD_NAMESPACE, 'id') }
        def names = (0..<starts.length).collect { starts.item(it).getAttributeNS(WORD_NAMESPACE, 'name') }
        verifyAll {
            result == new WordMarkdownConversion.BaseConversion.Outcome(new WordConversion.Converted())
            starts.length == 5
            ends.length == starts.length
            names.first() == '_PrunusQuote1'
            names.toSet().size() == starts.length
            ids.toSet().size() == starts.length
            (0..<ends.length).collect { ends.item(it).getAttributeNS(WORD_NAMESPACE, 'id') } == [ids[0], ids[2], ids[1], ids[3], ids[4]]
            xml.getElementsByTagNameNS(WORD_NAMESPACE, 'body').item(0).lastChild.localName == 'sectPr'
            WordReadback.of(output.toByteArray()).bodyTexts() == ['Opening', 'first', 'second', 'line one', 'line two', 'line three']
        }
    }

    def 'invalid base input produces a package refusal and leaves the sink empty'() {
        given:
        def output = new ByteArrayOutputStream()

        when:
        def result = WordMarkdownConversion.convert(new ByteArrayInputStream('plain text'.bytes), 'Next', WordLimitsBuilder.limits(), output)

        then:
        verifyAll {
            result == new WordMarkdownConversion.BaseConversion.Rejected(WordRejection.NOT_A_WORD_DOCUMENT)
            output.size() == 0
        }
    }

    def 'thread interruption cancels conversion of a base before its input is read or any output is written and preserves the flag'() {
        given:
        def output = new ByteArrayOutputStream()
        byte[] base = WordTemplateBuilder.template().paragraph('Opening').build()
        def input = new ByteArrayInputStream(base)
        Thread.currentThread().interrupt()

        when:
        def result = WordMarkdownConversion.convert(input, 'Next', WordLimitsBuilder.limits(), output)

        then:
        verifyAll {
            Thread.currentThread().isInterrupted()
            result == new WordMarkdownConversion.BaseConversion.Outcome(new WordConversion.Cancelled())
            input.available() == base.length
            output.size() == 0
        }

        cleanup:
        Thread.interrupted()
    }

    def 'thread interruption cancels conversion to a blank document before any output is written and preserves the flag'() {
        given:
        def output = new ByteArrayOutputStream()
        Thread.currentThread().interrupt()

        when:
        def result = WordMarkdownConversion.convert('Next', WordLimitsBuilder.limits(), output)

        then:
        verifyAll {
            Thread.currentThread().isInterrupted()
            result == new WordConversion.Cancelled()
            output.size() == 0
        }

        cleanup:
        Thread.interrupted()
    }
}
