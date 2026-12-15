package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.escapeOf
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.utf8
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes

import spock.lang.Specification

class JsonReaderLineColumnSpec extends Specification {

    private static final JsonLimits WIDE = new JsonLimits(1_000_000L, 8)
    private static final int REPEATED_LINES = 3000
    private static final int REPEATED_ELEMENTS = 3000
    private static final String EMOJI = '😀'

    def "token positions of #scenario start at one and count line breaks and code points"() {
        given:
        def reader = open(text)

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            seen*.line == lines
            seen*.column == columns
            reader.finish() == new JsonReadResult.Accepted()
        }

        where:
        scenario                         | text                                                         | lines                  | columns
        'a single line object'           | '{"a":1}'                                                    | [1L, 1L, 1L, 1L]       | [1L, 2L, 6L, 7L]
        'a carriage return line feed'    | '[\r\n1]'                                                    | [1L, 2L, 2L]           | [1L, 1L, 2L]
        'a line feed'                    | '[\n1]'                                                      | [1L, 2L, 2L]           | [1L, 1L, 2L]
        'mixed line breaks'              | '[\n1,\r\n 2]'                                               | [1L, 2L, 3L, 3L]       | [1L, 1L, 2L, 3L]
        'a supplementary character'      | '["' + EMOJI + '",1]'                                        | [1L, 1L, 1L, 1L]       | [1L, 2L, 6L, 7L]
        'a unicode escape'               | '["' + escapeOf(0x61) + '",1]'                               | [1L, 1L, 1L, 1L]       | [1L, 2L, 11L, 12L]
        'an escaped surrogate pair'      | '["' + escapeOf(0xD83D) + escapeOf(0xDE00) + '",1]'          | [1L, 1L, 1L, 1L]       | [1L, 2L, 17L, 18L]
        'a short escape'                 | '["a\\nb",1]'                                                | [1L, 1L, 1L, 1L]       | [1L, 2L, 9L, 10L]
        'a name with a supplementary'    | '{"k' + EMOJI + '":1}'                                       | [1L, 1L, 1L, 1L]       | [1L, 2L, 7L, 8L]
    }

    def "positions across lines, a supplementary name and an escape are tracked together"() {
        given:
        def text = '{\r\n  "k' + EMOJI + '":\r\n  ["' + escapeOf(0x41) + '"]\r\n}'

        when:
        def seen = drain(open(text).cursor())

        then:
        verifyAll {
            seen*.line == [1L, 2L, 3L, 3L, 3L, 4L]
            seen*.column == [1L, 3L, 3L, 4L, 12L, 1L]
        }
    }

    def "a syntax error after #scenario is reported at its line and column"() {
        given:
        def reader = open(text)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(line, column)
        }

        where:
        scenario                       | text                                         | line | column
        'a supplementary character'    | '["' + EMOJI + '",,]'                        | 1L   | 6L
        'a unicode escape'             | '["' + escapeOf(0x41) + '",,]'               | 1L   | 11L
        'blank lines'                  | '[\r\n\r\n  ,]'                              | 3L   | 3L
        'a line break before a NUL'    | '[\r\n ' + Character.toString(0) + ']'      | 2L   | 2L
    }

    def "an error far into a document of #lines lines is located after thousands of supplementary characters and escapes"() {
        given:
        def elementLine = '"' + EMOJI + escapeOf(0x41) + '",'
        def prefix = '[' + ('\r\n' + elementLine) * REPEATED_LINES
        def text = prefix + '\r\n' + ' ' * 7 + '"' + EMOJI + escapeOf(0x41) + '",,'
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(utf8(text), 1000), utf8Bytes(text), WIDE)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            seen.size() == 1 + REPEATED_LINES + 1
            seen[1].line == 2L
            seen[REPEATED_LINES].line == REPEATED_LINES + 1L
            seen[REPEATED_LINES].column == 1L
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(REPEATED_LINES + 2L, 18L)
        }

        where:
        lines = REPEATED_LINES
    }

    def "an error far along a single line is located after thousands of supplementary characters"() {
        given:
        def text = '[' + ('"' + EMOJI + '",') * REPEATED_ELEMENTS + ','
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(utf8(text), 997), utf8Bytes(text), WIDE)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 4L * REPEATED_ELEMENTS + 2L)
        }
    }
}
