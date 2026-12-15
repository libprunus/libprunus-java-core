package org.libprunus.json.fixture

import static org.libprunus.json.fixture.JsonCharacterFaults.escapeOf

import org.libprunus.json.JsonCursor
import org.libprunus.json.JsonStringSpan
import org.libprunus.json.JsonToken

final class StringSpanFixture {

    private static final String BACKSLASH = '\\'

    static final long NONE = -1L

    static final String DECODED_TEXT = 'a😀\n€𝄞😀z'

    static final String LITERAL =
            '"a😀' + BACKSLASH + 'n€𝄞' + escapeOf(0xD83D) + escapeOf(0xDE00) + 'z"'

    static final long LITERAL_BYTE_LENGTH = 29L

    static final List<List<Long>> LEGAL_OFFSETS = [
        [1L, 0L], [2L, 1L], [3L, NONE], [4L, NONE], [5L, NONE], [6L, 2L], [7L, NONE], [8L, 3L],
        [9L, NONE], [10L, NONE], [11L, 4L], [12L, NONE], [13L, NONE], [14L, NONE], [15L, 5L],
        [16L, NONE], [17L, NONE], [18L, NONE], [19L, NONE], [20L, NONE], [21L, NONE],
        [22L, NONE], [23L, NONE], [24L, NONE], [25L, NONE], [26L, NONE], [27L, 6L], [28L, 7L]
    ]

    static final List<Map> PLACEMENTS = [
        [name: 'root value', prefix: '', suffix: '', token: JsonToken.STRING],
        [name: 'member value', prefix: '{"x":1,"v":', suffix: '}', token: JsonToken.STRING],
        [name: 'member name', prefix: '{"x":1,', suffix: ':2}', token: JsonToken.MEMBER_NAME],
        [name: 'value after multibyte names', prefix: '{"€😀":1,"v":', suffix: '}', token: JsonToken.STRING]
    ]

    private StringSpanFixture() {}

    static String documentOf(Map placement) {
        placement.prefix + LITERAL + placement.suffix
    }

    static long startOf(Map placement) {
        placement.prefix.getBytes('UTF-8').length
    }

    static JsonStringSpan advanceToLiteral(JsonCursor cursor, JsonToken token) {
        while (cursor.next()) {
            if (cursor.token() == token && cursor.text() == DECODED_TEXT) {
                return cursor.stringSpan()
            }
        }
        throw new AssertionError('literal token not found')
    }

    static OptionalLong expectedAt(long count) {
        count == NONE ? OptionalLong.empty() : OptionalLong.of(count)
    }

    static Map<Long, OptionalLong> expectedMapping() {
        Map<Long, OptionalLong> mapping = [:]
        LEGAL_OFFSETS.each { List<Long> row -> mapping[row[0]] = expectedAt(row[1]) }
        mapping
    }

    static Map<Long, OptionalLong> observedMapping(JsonStringSpan span, long start) {
        Map<Long, OptionalLong> mapping = [:]
        LEGAL_OFFSETS.each { List<Long> row -> mapping[row[0]] = span.decodedCodePointAt(start + row[0]) }
        mapping
    }

    static List<List> spansOf(JsonCursor cursor) {
        List<List> spans = []
        while (cursor.next()) {
            JsonToken token = cursor.token()
            if (token == JsonToken.STRING || token == JsonToken.MEMBER_NAME) {
                JsonStringSpan span = cursor.stringSpan()
                assert span != null
                long start = span.sourceStart()
                long end = span.sourceEnd()
                List<OptionalLong> mapping = ((start + 1)..(end - 1)).collect { long offset ->
                    span.decodedCodePointAt(offset)
                }
                spans << [token, cursor.text(), start, end, mapping]
            }
        }
        spans
    }
}
