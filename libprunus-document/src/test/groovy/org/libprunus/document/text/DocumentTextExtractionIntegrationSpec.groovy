package org.libprunus.document.text

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.document.text.TextExtractionRefusal.*

import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import org.libprunus.document.word.WordDocuments
import org.libprunus.document.word.body.WordBodyLimits
import org.libprunus.document.word.body.WordBodyReading
import org.libprunus.document.word.body.WordBodyRefusal
import org.libprunus.document.word.body.WordBodyStructureLimit
import org.libprunus.document.word.body.WordBodyText
import org.libprunus.document.word.fixture.MalformedParts
import org.libprunus.document.word.fixture.SentinelXml
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.inspection.WordRejection
import org.libprunus.document.word.inspection.fixture.RejectedTemplates
import spock.lang.Specification

class DocumentTextExtractionIntegrationSpec extends Specification {
    private enum Entry { BODY, EXTRACTION }

    private static final String MOVE = '<w:moveFrom><w:r><w:delText>old</w:delText></w:r></w:moveFrom>' +
            '<w:moveTo><w:r><w:t>new</w:t></w:r></w:moveTo>'
    private static final String HIDDEN = '<w:r><w:rPr><w:vanish/></w:rPr><w:t>hidden</w:t></w:r>'
    private static final String VISIBLE = '<w:r><w:t>seen</w:t></w:r>'
    private static final String BREAKS = '<w:r><w:tab/><w:t>left</w:t><w:br/><w:t>right</w:t></w:r>'
    private static final String ACCEPTED = '<w:del><w:r><w:delText>old</w:delText></w:r></w:del>' +
            '<w:ins>' + VISIBLE + '</w:ins>'
    private static final String FIELD = '<w:r><w:fldChar w:fldCharType="begin"/></w:r>' +
            '<w:r><w:instrText>instruction</w:instrText></w:r>' +
            '<w:r><w:fldChar w:fldCharType="separate"/></w:r>' + VISIBLE +
            '<w:r><w:fldChar w:fldCharType="end"/></w:r>'
    private static final String CHOICE = '<mc:AlternateContent xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006">' +
            '<mc:Choice Requires="w">' + VISIBLE + '</mc:Choice>' +
            '<mc:Fallback><w:r><w:t>other</w:t></w:r></mc:Fallback></mc:AlternateContent>'

    private static WordBodyLimits.Builder bodyLimits() {
        WordBodyLimits.builder().maximumDepth(64).maximumNodes(10000).maximumOutputBytes(4096).cancelled { false }
    }

    def 'extracts accepted visible Word runs and fields in body order through both entry points'() {
        given:
        byte[] original = WordTemplateBuilder.template().paragraph('A', SentinelXml.SENTINEL, 'B')
                .header('Header').footer('Footer').build()
        def input = new BorrowedInput(SentinelXml.replaceRun(original, runs))

        when:
        def result = switch (entry) {
            case Entry.BODY -> WordBodyText.read(input, WordLimitsBuilder.limits(), bodyLimits().build())
            case Entry.EXTRACTION -> TextExtraction.extract(TextRequests.extract('pages.DocX', input).build())
        }

        then:
        verifyAll {
            result == (entry == Entry.BODY ? new WordBodyReading.Read(expected) :
                    new TextExtractionResult.Extracted(expected))
            !input.closed
        }

        where:
        [entry, sample] << [Entry.values().toList(), [
            [HIDDEN, 'AB'], [ACCEPTED, 'AseenB'], [MOVE, 'AnewB'], [BREAKS, 'A\tleft\nrightB'],
            [FIELD, 'AseenB'], [CHOICE, 'AseenB']
        ]].combinations()
        runs = sample[0]
        expected = sample[1]
    }

    def 'preserves row and cell separators and emits hyperlink labels without their targets'() {
        given:
        def input = new BorrowedInput(WordTemplateBuilder.template().paragraph('Summary')
                .table([['Left', '', 'Right'], ['One', 'Two', 'Three']])
                .hyperlinkParagraph('', 'Details', '').build())

        when:
        def result = TextExtraction.extract(TextRequests.extract('pages.docx', input).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted('Summary\n\nLeft\t\tRight\nOne\tTwo\tThree\n\nDetails')
            !input.closed
        }
    }

    def 'accepts a deleted paragraph boundary without adding a blank line'() {
        given:
        byte[] document = WordTemplateBuilder.template().paragraph(SentinelXml.SENTINEL).paragraph('B').build()
        String paragraph = '<w:p><w:pPr><w:rPr><w:del/></w:rPr></w:pPr><w:r><w:t>A</w:t></w:r></w:p>'
        def input = new BorrowedInput(SentinelXml.replaceParagraph(document, paragraph))

        when:
        def result = TextExtraction.extract(TextRequests.extract('pages.docx', input).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted('AB')
            !input.closed
        }
    }

    def 'refuses incomplete fields and unprovable style chains without exposing preceding text'() {
        given:
        byte[] document = WordTemplateBuilder.template().paragraph('prefix', SentinelXml.SENTINEL).build()
        def input = new BorrowedInput(SentinelXml.replaceRun(document, runs))

        when:
        def result = switch (entry) {
            case Entry.BODY -> WordBodyText.read(input, WordLimitsBuilder.limits(), bodyLimits().build())
            case Entry.EXTRACTION -> TextExtraction.extract(TextRequests.extract('pages.docx', input).build())
        }

        then:
        verifyAll {
            result == (entry == Entry.BODY ? new WordBodyReading.Refused(bodyReason) :
                    new TextExtractionResult.Refused(reason))
            !input.closed
        }

        where:
        [entry, sample] << [Entry.values().toList(), [
            ['<w:r><w:fldChar w:fldCharType="begin"/></w:r>',
             WordBodyRefusal.UNSUPPORTED_BODY_STRUCTURE, WORD_UNSUPPORTED_BODY_STRUCTURE],
            ['<w:r><w:rPr><w:rStyle w:val="AbsentStyle"/></w:rPr><w:t>body</w:t></w:r>',
             WordBodyRefusal.VISIBILITY_UNDETERMINED, WORD_VISIBILITY_UNDETERMINED]
        ]].combinations()
        runs = sample[0]
        bodyReason = sample[1]
        reason = sample[2]
    }

    def 'distinguishes body depth and nodes while package and emitted bytes fit'() {
        given:
        def input = new BorrowedInput(WordTemplateBuilder.documentOf(['A']))
        def limits = bodyLimits().maximumDepth(depth).maximumNodes(nodes).build()

        when:
        def result = WordBodyText.read(input, WordLimitsBuilder.limits(), limits)

        then:
        verifyAll {
            result == new WordBodyReading.StructureLimit(expected)
            !input.closed
        }

        where:
        depth | nodes || expected
        0     | 100   || WordBodyStructureLimit.DEPTH
        64    | 0     || WordBodyStructureLimit.NODES
    }

    def 'charges only the visible Word body bytes and rejects one byte below its exact length'() {
        given:
        def input = new BorrowedInput(WordTemplateBuilder.documentOf(['A', '𠮷']))
        def limits = TextRequests.limits().maximumOutputBytes(bytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('pages.docx', input).limits(limits).build())

        then:
        verifyAll {
            result == expected
            !input.closed
        }

        where:
        bytes || expected
        7     || new TextExtractionResult.Extracted('A\n\n𠮷')
        6     || new TextExtractionResult.Refused(OUTPUT_LIMIT)
    }

    def 'maps the real Word package refusal while keeping the original source open'() {
        given:
        def input = new BorrowedInput(sample.bytes)
        def limits = TextRequests.limits().word(sample.limits).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('pages.docx', input).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(expected)
            !input.closed
        }

        where:
        sample << RejectedTemplates.rejected()
        expected = switch (sample.rejection) {
            case WordRejection.TOO_LARGE -> INPUT_LIMIT
            case WordRejection.NOT_A_WORD_DOCUMENT -> INVALID_INPUT
            case WordRejection.ENCRYPTED -> WORD_ENCRYPTED
            case WordRejection.UNPACKED_TOO_LARGE -> WORD_EXPANDED_LIMIT
            case WordRejection.TOO_MANY_PACKAGE_ENTRIES -> WORD_MEMBER_LIMIT
            case WordRejection.TOO_COMPLEX -> STRUCTURAL_LIMIT
            case WordRejection.RELATIONSHIPS_UNREADABLE -> WORD_RELATIONSHIPS_UNREADABLE
            case WordRejection.XML_DTD_FORBIDDEN -> WORD_XML_DTD_FORBIDDEN
            case WordRejection.AMBIGUOUS_PACKAGE_MEMBER -> WORD_AMBIGUOUS_MEMBER
            case WordRejection.INCONSISTENT_PACKAGE_ENTRY -> WORD_INCONSISTENT_PACKAGE_ENTRY
            case WordRejection.EXTERNAL_RELATIONSHIP_NOT_ALLOWED -> throw new AssertionError(sample.label)
        }
    }

    def 'preserves the specific checked package refusal for unreadable relationships and a document type declaration'() {
        given:
        byte[] document = WordTemplateBuilder.documentOf(['Visible'])
        def input = new BorrowedInput(MalformedParts.replacing(document, part, replacement))

        when:
        def result = TextExtraction.extract(TextRequests.extract('notes.docx', input).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(expected)
            !input.closed
        }

        where:
        part                | replacement                              || expected
        '_rels/.rels'       | '<Relationships><Relationship'           || WORD_RELATIONSHIPS_UNREADABLE
        'docProps/core.xml' | '<!DOCTYPE properties><properties/>'     || WORD_XML_DTD_FORBIDDEN
    }

    def 'applies the outer byte limit before the Word package reader and probes just one more byte'() {
        given:
        byte[] document = WordTemplateBuilder.documentOf(['Complete'])
        def input = new BorrowedInput(document)
        int bytes = document.length - missing
        def limits = TextRequests.limits().maximumInputBytes(bytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('pages.docx', input).limits(limits).build())

        then:
        verifyAll {
            result == expected
            input.consumed == Math.min(document.length, bytes + 1)
            !input.closed
        }

        where:
        missing || expected
        0       || new TextExtractionResult.Extracted('Complete')
        2       || new TextExtractionResult.Refused(INPUT_LIMIT)
    }

    def 'propagates borrowed stream IO failures through every extraction format'() {
        given:
        def input = new BorrowedInput(content)
        input.failureAt = 2

        when:
        TextExtraction.extract(TextRequests.extract(name, input).build())

        then:
        IOException failure = thrown()
        verifyAll {
            failure.is(input.failure)
            input.consumed == input.failureAt
            !input.closed
        }

        where:
        name         | content
        'notes.txt'  | 'Complete'.getBytes(UTF_8)
        'notes.md'   | '**Complete**'.getBytes(UTF_8)
        'notes.docx' | WordTemplateBuilder.documentOf(['Complete'])
    }

    def 'plain text counts every scalar width, joins a pair split by a polling chunk and refuses the first excess byte'() {
        given:
        String content = 'a' * 1023 + '😀' + 'b'
        def input = new BorrowedInput(content.getBytes(UTF_8))
        def limits = TextRequests.limits().maximumOutputBytes(bytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('notes.txt', input).limits(limits).build())

        then:
        result == expected

        where:
        bytes || expected
        1028  || new TextExtractionResult.Extracted('a' * 1023 + '😀' + 'b')
        1027  || new TextExtractionResult.Refused(OUTPUT_LIMIT)
    }

    def 'cancellation while output is being counted returns no partial text'() {
        given:
        def input = new BorrowedInput(('a' * 20000).getBytes(UTF_8))
        int polls = 0
        def request = TextRequests.extract(name, input).cancelled { polls++ >= allowedPolls }.build()

        when:
        def result = TextExtraction.extract(request)

        then:
        result == new TextExtractionResult.Cancelled()

        where:
        name       | allowedPolls
        'a.txt'    | 0
        'a.txt'    | 5
        'a.txt'    | 25
        'a.md'     | 0
        'a.md'     | 5
    }

    def 'Markdown extraction emits the visible text of nested blocks, tables, footnotes and skipped HTML'() {
        given:
        def input = new BorrowedInput(source.getBytes(UTF_8))

        when:
        def result = TextExtraction.extract(TextRequests.extract('notes.md', input).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted(expected)
            !input.closed
        }

        where:
        source                                                       || expected
        '> outer\n>\n> > inner\n\n- one\n- two'                      || 'outer\n\ninner\n\none\ntwo'
        '| A | B |\n| - | - |\n| 1 | 2 | 3 |\n| 4 |'                || 'A\tB\n1\t2\n4\t'
        '| A | B |\n| - | - |\n| 1 |  |'                           || 'A\tB\n1\t'
        'Fact[^n] here.\n\n[^n]: Note text.'                         || 'Fact[^1] here.\n\n[^1] Note text.'
        'a <b>x</b>\n\n<div>hidden</div>\n\nz'                       || 'a x\n\nz'
        '[Docs](https://example.org/) and ![chart](chart.png)'       || 'Docs and '
    }

    def 'Word extraction refuses a body nested beyond the default depth and keeps a shallow one'() {
        given:
        byte[] document = WordTemplateBuilder.template().paragraph(SentinelXml.SENTINEL).build()
        String paragraph = '<w:p>' + '<w:ins>' * nesting + VISIBLE + '</w:ins>' * nesting + '</w:p>'
        def input = new BorrowedInput(SentinelXml.replaceParagraph(document, paragraph))

        when:
        def result = TextExtraction.extract(TextRequests.extract('pages.docx', input).build())

        then:
        verifyAll {
            result == expected
            !input.closed
        }

        where:
        nesting                                  || expected
        2                                        || new TextExtractionResult.Extracted('seen')
        WordLimits.DEFAULT_XML_DEPTH + 1         || new TextExtractionResult.Refused(STRUCTURAL_LIMIT)
    }
}
