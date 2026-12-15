package org.libprunus.document

import static java.nio.charset.StandardCharsets.UTF_8

import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.template.mapping.TemplateValueMapper
import org.libprunus.document.template.mapping.ValueTree
import org.libprunus.document.template.syntax.TemplateField
import org.libprunus.document.text.TextDecoding
import org.libprunus.document.text.TextExtraction
import org.libprunus.document.text.TextExtractionRefusal
import org.libprunus.document.text.TextExtractionResult
import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextRequests
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonNull
import org.libprunus.json.JsonObject
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock('org.libprunus.document')
class DocumentRefusalLoggingIntegrationSpec extends Specification {
    private static final String PRIVATE_TEXT = 'private-body-text'
    private static final String PRIVATE_NAME = 'private-file-name'

    private static List<String> messages(RefusalLog log, String stage) {
        log.events()
                .findAll { it[0] == DocumentRefusal.name }
                .collect { it[2] as String }
                .findAll { it.endsWith('stage=' + stage) }
    }

    private static boolean disclosesNothing(RefusalLog log) {
        log.events().every { event ->
            [PRIVATE_TEXT, PRIVATE_NAME].every { !(event[2] as String).contains(it) }
        }
    }

    def 'a public decode refusal records its own reason once at the decoding stage and a decoded text records nothing'() {
        given:
        def log = new RefusalLog()
        def input = new BorrowedInput(content)

        when:
        TextDecoding.decode(TextRequests.decode(input).maximumInputBytes(inputBytes).maximumCharacters(characters).build())

        then:
        verifyAll {
            messages(log, 'TEXT_DECODING') == expected.collect { 'Document refused: rule=' + it + ' stage=TEXT_DECODING' }
            log.events().size() == expected.size()
            disclosesNothing(log)
        }

        cleanup:
        log?.close()

        where:
        content                           | inputBytes     | characters        || expected
        [0xc3, 0x28] as byte[]            | Long.MAX_VALUE | Integer.MAX_VALUE || ['INVALID_ENCODING']
        PRIVATE_TEXT.getBytes(UTF_8)      | 4L             | Integer.MAX_VALUE || ['INPUT_LIMIT']
        PRIVATE_TEXT.getBytes(UTF_8)      | Long.MAX_VALUE | 4                 || ['CHARACTER_LIMIT']
        PRIVATE_TEXT.getBytes(UTF_8)      | Long.MAX_VALUE | Integer.MAX_VALUE || []
    }

    def 'a public extraction refusal records one event with the extraction reason and no input detail'() {
        given:
        def log = new RefusalLog()
        def input = new BorrowedInput(content)
        def limits = TextRequests.limits().maximumOutputBytes(outputBytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract(name, input).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(reason)
            messages(log, 'TEXT_EXTRACTION') == ['Document refused: rule=' + reason.name() + ' stage=TEXT_EXTRACTION']
            messages(log, 'TEXT_DECODING').empty
            disclosesNothing(log)
        }

        cleanup:
        log?.close()

        where:
        name                     | content                  | outputBytes || reason
        PRIVATE_NAME + '.xyz'    | PRIVATE_TEXT.getBytes(UTF_8) | 1024        || TextExtractionRefusal.UNSUPPORTED_INPUT
        PRIVATE_NAME + '.txt'    | [0xc3, 0x28] as byte[]   | 1024        || TextExtractionRefusal.INVALID_INPUT
        PRIVATE_NAME + '.txt'    | PRIVATE_TEXT.getBytes(UTF_8) | 4           || TextExtractionRefusal.OUTPUT_LIMIT
        PRIVATE_NAME + '.md'     | PRIVATE_TEXT.getBytes(UTF_8) | 4           || TextExtractionRefusal.OUTPUT_LIMIT
        PRIVATE_NAME + '.docx'   | PRIVATE_TEXT.getBytes(UTF_8) | 1024        || TextExtractionRefusal.INVALID_INPUT
    }

    def 'a markdown refusal reaching extraction is recorded once by the markdown parser and not again by the extraction boundary'() {
        given:
        def log = new RefusalLog()
        def limits = TextRequests.limits().markdown(markdownLimits.build()).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract(PRIVATE_NAME + '.md',
                new BorrowedInput(source.getBytes(UTF_8))).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(reason)
            log.events().size() == 1
            log.events().every { it[0] == MarkdownRefusal.name }
            messages(log, 'TEXT_EXTRACTION').empty
            disclosesNothing(log)
        }

        cleanup:
        log?.close()

        where:
        source                       | markdownLimits                              || reason
        '> > ' + PRIVATE_TEXT        | MarkdownLimits.builder().maximumNesting(1)  || TextExtractionRefusal.STRUCTURAL_LIMIT
        '**' + PRIVATE_TEXT + '**'   | MarkdownLimits.builder().maximumNodes(1)    || TextExtractionRefusal.STRUCTURAL_LIMIT
    }

    def 'an extraction input over the byte limit records the extraction reason once and not the decoding reason'() {
        given:
        def log = new RefusalLog()
        def limits = TextRequests.limits().maximumInputBytes(4L).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract(PRIVATE_NAME + '.txt',
                new BorrowedInput(PRIVATE_TEXT.getBytes(UTF_8))).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(TextExtractionRefusal.INPUT_LIMIT)
            messages(log, 'TEXT_EXTRACTION') == ['Document refused: rule=INPUT_LIMIT stage=TEXT_EXTRACTION']
            messages(log, 'TEXT_DECODING').empty
            disclosesNothing(log)
        }

        cleanup:
        log?.close()
    }

    def 'an accepted extraction records nothing'() {
        given:
        def log = new RefusalLog()

        when:
        def result = TextExtraction.extract(TextRequests.extract('notes.txt',
                new BorrowedInput(PRIVATE_TEXT.getBytes(UTF_8))).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted(PRIVATE_TEXT)
            log.events().empty
        }

        cleanup:
        log?.close()
    }

    def 'a mapping failure records its mismatch reason once at the mapping stage and no value position'() {
        given:
        def log = new RefusalLog()
        def tree = ValueTree.builder(new JsonObject([new JsonMember(PRIVATE_NAME, JsonNull.NULL)])).build()

        when:
        TemplateValueMapper.map(tree, [new TemplateField.Text(PRIVATE_NAME)])

        then:
        verifyAll {
            messages(log, 'VALUE_MAPPING') == ['Document refused: rule=NULL_VALUE stage=VALUE_MAPPING']
            log.events().size() == 1
            disclosesNothing(log)
        }

        cleanup:
        log?.close()
    }
}
