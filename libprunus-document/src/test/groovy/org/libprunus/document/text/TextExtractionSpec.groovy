package org.libprunus.document.text

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.document.text.TextExtractionRefusal.*

import org.libprunus.document.markdown.MarkdownParsing
import org.libprunus.document.markdown.MarkdownPlainText
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.text.fixture.BorrowedInput
import org.libprunus.document.text.fixture.TextEncoding
import org.libprunus.document.text.fixture.TextRequests
import spock.lang.Specification

class TextExtractionSpec extends Specification {
    def 'selects literal or visible text from the final trusted suffix for every encoding'() {
        given:
        def input = new BorrowedInput(encoding.encode('**a**\r\nb\rc\n𠮷'))
        def request = TextRequests.extract(name, input).build()

        when:
        def result = TextExtraction.extract(request)

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted(expected)
            !input.closed
        }

        where:
        [encoding, name] << [TextEncoding.values().toList(), ['book.md.TXT', 'book.txt.MD']].combinations()
        expected = name.endsWith('TXT') ? '**a**\nb\nc\n𠮷' : 'a b c 𠮷'
    }

    def 'unsupported suffixes take precedence over cancellation without reading the stream'() {
        given:
        def input = new BorrowedInput('**body**'.getBytes(UTF_8))
        def request = TextRequests.extract(name, input).cancelled { true }.build()

        when:
        def result = TextExtraction.extract(request)

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(UNSUPPORTED_INPUT)
            input.consumed == 0
            input.endProbes == 0
            !input.closed
        }

        where:
        name << ['book.md.zip', 'book.', 'book．md', 'book.txt ']
    }

    def 'preserves the second signature as visible Markdown body and charges it to the parser'() {
        given:
        def input = new BorrowedInput(encoding.encode('\uFEFF**x**'))
        def limits = TextRequests.limits()
                .markdown(MarkdownLimits.builder().maximumSourceCharacters(sourceLimit).build()).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('notes.md', input).limits(limits).build())

        then:
        verifyAll {
            result == expected
            !input.closed
        }

        where:
        [encoding, sourceLimit] << [TextEncoding.values().findAll { it.signed }, [5, 6]].combinations()
        expected = sourceLimit == 6 ? new TextExtractionResult.Extracted('\uFEFFx') :
                new TextExtractionResult.Refused(INPUT_LIMIT)
    }

    def 'charges only emitted UTF8 bytes after line normalization or Markdown rendering'() {
        given:
        def input = new BorrowedInput(source.getBytes(UTF_8))
        def limits = TextRequests.limits().maximumOutputBytes(bytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract(name, input).limits(limits).build())

        then:
        verifyAll {
            result == expected
            !input.closed
        }

        where:
        name       | source                                    | bytes || expected
        'body.txt' | 'a\r\n𠮷'                                 | 6     || new TextExtractionResult.Extracted('a\n𠮷')
        'body.txt' | 'a\r\n𠮷'                                 | 5     || new TextExtractionResult.Refused(OUTPUT_LIMIT)
        'body.md'  | '# [𠮷](https://example.org/long)'        | 4     || new TextExtractionResult.Extracted('𠮷')
        'body.md'  | '# [𠮷](https://example.org/long)'        | 3     || new TextExtractionResult.Refused(OUTPUT_LIMIT)
        'body.md'  | '---'                                     | 0     || new TextExtractionResult.Extracted('')
        'body.txt' | ''                                        | 0     || new TextExtractionResult.Extracted('')
    }

    def 'preserves line endings and complete scalars across normalization chunks at the exact output limit'() {
        given:
        String prefix = 'a' * 1023
        String source = prefix + boundary + 'z'
        def input = new BorrowedInput(source.getBytes(UTF_8))
        def limits = TextRequests.limits().maximumOutputBytes(prefix.length() + tailBytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('note.txt', input).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Extracted(prefix + tail)
            !input.closed
        }

        where:
        boundary | tailBytes || tail
        '\r\n'   | 2         || '\nz'
        '𠮷'     | 5         || '𠮷z'
    }

    def 'counts the actual visible Markdown separators code and empty cells'() {
        given:
        String source = '# Title\n\nA  \nB\n\n| L |  | R |\n| - | - | - |\n| one | two | three |\n\n~~~\nEnd\n~~~'
        String visible = 'Title\n\nA\nB\n\nL\t\tR\none\ttwo\tthree\n\nEnd\n'
        def input = new BorrowedInput(source.getBytes(UTF_8))
        def limits = TextRequests.limits().maximumOutputBytes(visible.length() - missing).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('note.md', input).limits(limits).build())

        then:
        verifyAll {
            result == (missing == 0 ? new TextExtractionResult.Extracted(visible) :
                    new TextExtractionResult.Refused(OUTPUT_LIMIT))
            !input.closed
        }

        where:
        missing << [0, 1]
    }

    def 'applies independent Markdown source table nesting and node limits before publishing text'() {
        given:
        def input = new BorrowedInput(source.getBytes(UTF_8))
        def limits = TextRequests.limits().markdown(markdown.build()).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract('notes.md', input).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(reason)
            !input.closed
        }

        where:
        source                  | markdown                                           || reason
        '# title'               | MarkdownLimits.builder().maximumSourceCharacters(1) || INPUT_LIMIT
        '> > nested'            | MarkdownLimits.builder().maximumNesting(1)         || STRUCTURAL_LIMIT
        '**visible**'           | MarkdownLimits.builder().maximumNodes(1)           || STRUCTURAL_LIMIT
        '|a|b|\n|-|-|\n|c|d|'   | MarkdownLimits.builder().maximumTableCells(1)       || STRUCTURAL_LIMIT
    }

    def 'refuses invalid encoding in each text format and stops immediately past the raw byte limit'() {
        given:
        def input = new BorrowedInput([0xff, 0x41, 0x42, 0x43] as byte[])
        def limits = TextRequests.limits().maximumInputBytes(bytes).build()

        when:
        def result = TextExtraction.extract(TextRequests.extract(name, input).limits(limits).build())

        then:
        verifyAll {
            result == new TextExtractionResult.Refused(reason)
            input.consumed == consumed
            !input.closed
        }

        where:
        [name, bytes] << [['notes.txt', 'notes.md'], [1, 4]].combinations()
        reason = bytes == 1 ? INPUT_LIMIT : INVALID_INPUT
        consumed = bytes == 1 ? 2 : 4
    }

    def 'cancels on the active Markdown parse or visible emission without exposing a prefix'() {
        given:
        def input = new BorrowedInput('Start **middle** end'.getBytes(UTF_8))
        def request = TextRequests.extract('notes.md', input).cancelled {
            StackWalker.getInstance().walk { frames ->
                frames.anyMatch { it.className == phase.name }
            }
        }.build()

        when:
        def result = TextExtraction.extract(request)

        then:
        verifyAll {
            result == new TextExtractionResult.Cancelled()
            input.consumed == input.content.length
            !input.closed
        }

        where:
        phase << [MarkdownParsing, MarkdownPlainText]
    }

    def 'cancellation before a supported read leaves the borrowed stream untouched'() {
        given:
        def input = new BorrowedInput([1] as byte[])
        def request = TextRequests.extract(name, input).cancelled { true }.build()

        when:
        def result = TextExtraction.extract(request)

        then:
        verifyAll {
            result == new TextExtractionResult.Cancelled()
            input.consumed == 0
            input.endProbes == 0
            !input.closed
        }

        where:
        name << ['notes.txt', 'notes.md', 'notes.docx']
    }
}
