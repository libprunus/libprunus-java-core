package org.libprunus.document.word

import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import org.libprunus.document.word.fixture.MarkdownShapes
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import spock.lang.Specification

class MarkdownConversionIntegrationSpec extends Specification {

    private static final LocalDateTime FIXED_ENTRY_TIME = LocalDateTime.of(1980, 1, 1, 0, 0)

    private static WordConversion convert(String markdown, Map<String, Object> limits = [:], ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        WordDocuments.fromMarkdown(markdown, WordLimitsBuilder.limits(limits), out)
    }

    def 'a value that converts is Converted and its document is written'() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()

        when:
        WordConversion result = convert('# Summary\n\nNotes.', [:], out)

        then:
        verifyAll {
            result instanceof WordConversion.Converted
            WordReadback.of(out.toByteArray()).bodyTexts() == ['Summary', 'Notes.']
        }
    }

    def 'a value the library refuses is Unconverted with the reason and nothing is written'() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()

        when:
        WordConversion result = convert(markdown, limits, out)

        then:
        verifyAll {
            result == new WordConversion.Unconverted(reason)
            out.size() == 0
        }

        where:
        markdown                    | limits                      || reason
        'x' * 21                    | [maximumValueCharacters: 20] || WordValueRefusal.VALUE_TOO_LONG
        MarkdownShapes.quotes(3)    | [maximumNesting: 2]          || WordValueRefusal.NESTING_TOO_DEEP
        'code\u0001'                | [:]                          || WordValueRefusal.UNSTORABLE_CHARACTER
    }

    def 'the same value gives the same bytes, every zip entry carries one fixed time and no time of creation is written'() {
        given:
        ByteArrayOutputStream first = new ByteArrayOutputStream()
        ByteArrayOutputStream second = new ByteArrayOutputStream()

        when:
        convert('# Summary\n\n- notes', [:], first)
        convert('# Summary\n\n- notes', [:], second)
        List<LocalDateTime> times = []
        String core = null
        new ZipInputStream(new ByteArrayInputStream(first.toByteArray())).withCloseable { ZipInputStream input ->
            def entry
            while ((entry = input.nextEntry) != null) {
                times << entry.timeLocal
                if (entry.name == 'docProps/core.xml') {
                    core = new String(input.readAllBytes(), 'UTF-8')
                }
            }
        }

        then:
        verifyAll {
            first.toByteArray() == second.toByteArray()
            !times.isEmpty()
            times.every { it == FIXED_ENTRY_TIME }
            core != null
            !core.contains('created')
            !core.contains('modified')
        }
    }
}
