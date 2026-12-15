package org.libprunus.document.word

import ch.qos.logback.classic.Level
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import org.libprunus.document.DocumentRefusal
import org.libprunus.document.markdown.fixture.MarkdownBudgetCase
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.markdown.WordConversion
import org.libprunus.document.word.markdown.fixture.MarkdownShapes
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.ResourceLock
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

    @ResourceLock('org.libprunus.document')
    def 'an explicitly raised Markdown source limit writes the full paragraph without a refusal event'() {
        given:
        int length = MarkdownLimits.SOURCE_CHARACTERS + 1
        String source = 'x' * (length - 1) + 'z'
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()

        when:
        MarkdownLimits markdownLimits = MarkdownLimits.builder().maximumSourceCharacters(length).build()
        WordConversion result = convert(source, [maximumValueCharacters: length, markdownLimits: markdownLimits], out)

        then:
        List<String> paragraphs = out.size() == 0 ? [] : WordReadback.of(out.toByteArray()).bodyTexts()
        List<Integer> lengths = paragraphs*.length()
        List<String> ends = paragraphs.collect { it.take(1) + it.takeRight(1) }
        verifyAll {
            result instanceof WordConversion.Converted
            lengths == [length]
            ends == ['xz']
            log.events().empty
        }

        cleanup:
        log?.close()
    }

    @ResourceLock('org.libprunus.document')
    def 'Word conversion over its #policy limit logs one redacted refusal and writes no bytes'() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        String link = MarkdownBudgetCase.LINK
        String source = link + ('x' * (length - link.length()))
        RefusalLog log = new RefusalLog()

        when:
        WordConversion result = convert(source, [maximumValueCharacters: wordLimit], out)

        then:
        verifyAll {
            result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            out.size() == 0
            log.events() == [[loggerOwner.name, Level.DEBUG, message, null]]
        }

        cleanup:
        log?.close()

        where:
        policy             | length                               | wordLimit                            || loggerOwner     | message
        'Markdown default' | MarkdownLimits.SOURCE_CHARACTERS + 1 | MarkdownLimits.SOURCE_CHARACTERS + 1 || MarkdownRefusal | MarkdownBudgetCase.SOURCE_CHARACTERS.parseMessage()
        'Word value'       | 65                                   | 64                                   || DocumentRefusal | 'Document refused: rule=VALUE_CHARACTERS stage=WORD_MARKDOWN_VALUE'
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
            core?.contains('<cp:coreProperties')
            !core.contains('created')
            !core.contains('modified')
        }
    }
}
