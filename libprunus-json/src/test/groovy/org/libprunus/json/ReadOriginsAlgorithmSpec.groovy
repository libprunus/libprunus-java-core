package org.libprunus.json

import spock.lang.Specification

class ReadOriginsAlgorithmSpec extends Specification {

    private static final int MARK_BLOCK_CAPACITY = 256
    private static final String EMOJI = new String(Character.toChars(0x1F600))
    private static final long RANDOM_SEED = 20261128L

    private static int utf8Length(int codePoint) {
        codePoint < 0x80 ? 1 : codePoint < 0x800 ? 2 : codePoint < 0x10000 ? 3 : 4
    }

    private static ReadOrigins fed(String text) {
        def origins = new ReadOrigins()
        long byteEnd = 0
        text.codePoints().forEach {
            byteEnd += utf8Length(it)
            origins.acceptCodePoint(it, byteEnd)
        }
        origins
    }

    private static String randomText(int length, List<String> alphabet) {
        def random = new Random(RANDOM_SEED)
        (1..length).collect { alphabet[random.nextInt(alphabet.size())] }.join()
    }

    private static List<LineColumn> expectedPositions(String text) {
        List<LineColumn> positions = []
        long line = 1
        long column = 1
        int previous = -1
        int index = 0
        while (index < text.length()) {
            int codePoint = text.codePointAt(index)
            int units = Character.charCount(codePoint)
            units.times { positions << new LineColumn(line, column) }
            if (codePoint == 13 || codePoint == 10) {
                if (!(codePoint == 10 && previous == 13)) {
                    line++
                }
                column = 1
            } else {
                column++
            }
            previous = codePoint
            index += units
        }
        positions << new LineColumn(line, column)
        positions
    }

    def "offset counts UTF-16 units of every accepted code point"() {
        expect:
        fed(text).offset() == expected

        where:
        text           || expected
        ''             || 0L
        'ab'           || 2L
        "a${EMOJI}b"   || 4L
        '\uFFFF'       || 1L
        'a\r\nb'       || 4L
    }

    def "positions of plain text count columns from one"() {
        given:
        def origins = fed('ab')

        expect:
        [0, 1, 2].collect { origins.position(it) } == [new LineColumn(1L, 1L), new LineColumn(1L, 2L), new LineColumn(1L, 3L)]
    }

    def "line break #name starts the next line at column one for the character after it"() {
        given:
        def origins = fed(text)

        expect:
        origins.position(offsetAfterBreak) == new LineColumn(expectedLine, 1L)

        where:
        name       | text      | offsetAfterBreak || expectedLine
        'LF'       | 'a\nb'    | 2                || 2L
        'CR'       | 'a\rb'    | 2                || 2L
        'CRLF'     | 'a\r\nb'  | 3                || 2L
        'LF CR'    | 'a\n\rb'  | 3                || 3L
        'CR CR'    | 'a\r\rb'  | 3                || 3L
        'LF LF'    | 'a\n\nb'  | 3                || 3L
    }

    def "a supplementary character occupies two offsets and one column"() {
        given:
        def origins = fed("a${EMOJI}b")

        expect:
        [0, 1, 2, 3, 4].collect { origins.position(it) } == [
            new LineColumn(1L, 1L), new LineColumn(1L, 2L), new LineColumn(1L, 2L), new LineColumn(1L, 3L), new LineColumn(1L, 4L)]
    }

    def "every offset of a long random text across many mark blocks resolves like an independent line and column count"() {
        given:
        def text = randomText(3000, ['a', '\n', '\r', EMOJI, ' ', 'bc'])
        def origins = fed(text)
        def expected = expectedPositions(text)

        when:
        def actual = (0..text.length()).collect { origins.position(it) }

        then:
        verifyAll {
            origins.@coordinates.size() > 2
            expected.size() == actual.size()
            actual == expected
        }
    }

    def "a whitespace run that starts at offset zero is one run and not one per character"() {
        given:
        def origins = fed('  a')

        expect:
        origins.firstNonWhitespaceFrom(0L) == 2L
    }

    def "a whitespace only input is one open run from offset zero"() {
        given:
        def origins = fed('  ')

        expect:
        [0L, 1L].collect { origins.firstNonWhitespaceFrom(it) } == [2L, 2L]
    }

    def "firstNonWhitespaceFrom returns the target when no whitespace run precedes it and nothing is open"() {
        given:
        def origins = fed('ab  c')

        expect:
        origins.firstNonWhitespaceFrom(0L) == 0L
    }

    def "firstNonWhitespaceFrom returns the end of the run the target lies in"() {
        given:
        def origins = fed('ab  c')

        expect:
        [2L, 3L].collect { origins.firstNonWhitespaceFrom(it) } == [4L, 4L]
    }

    def "firstNonWhitespaceFrom returns the target after a run ends and the end of the next run when inside it"() {
        given:
        def origins = fed('a  b c')

        expect:
        [3L, 4L, 5L].collect { origins.firstNonWhitespaceFrom(it) } == [3L, 5L, 5L]
    }

    def "firstNonWhitespaceFrom inside a run that is still open returns the offset reached so far"() {
        given:
        def origins = fed('ab  ')

        expect:
        [2L, 3L].collect { origins.firstNonWhitespaceFrom(it) } == [4L, 4L]
    }

    def "firstNonWhitespaceFrom before an open run returns the target"() {
        given:
        def origins = fed('ab  ')

        expect:
        [0L, 1L].collect { origins.firstNonWhitespaceFrom(it) } == [0L, 1L]
    }

    def "firstNonWhitespaceFrom matches an independent scan over many runs across several mark blocks"() {
        given:
        def text = randomText(6000, ['a', ' ', '\t', '\r', '\n', ' '])
        def origins = fed(text)
        int endOffset = text.length()
        List<Long> expected = Arrays.asList(new Long[endOffset + 1])
        int nextNonWhitespace = endOffset
        expected.set(endOffset, (long) endOffset)
        for (int offset = endOffset - 1; offset >= 0; offset--) {
            if (' \t\r\n'.indexOf(text.charAt(offset) as String) < 0) {
                nextNonWhitespace = offset
            }
            expected.set(offset, (long) nextNonWhitespace)
        }

        when:
        def actual = (0..text.length()).collect { origins.firstNonWhitespaceFrom(it) }

        then:
        verifyAll {
            origins.@whitespace.size() > 2
            actual == expected
        }
    }

    def "discardBefore keeps a single partly filled mark block even when every mark is behind the offset"() {
        given:
        def origins = fed('\n' * 100)

        when:
        origins.discardBefore(100_000L)

        then:
        verifyAll {
            origins.@coordinates.size() == 1
            origins.@baseOffset == 0
        }
    }

    def "discardBefore removes a single full mark block exactly when its last mark is not past the offset"() {
        given:
        def origins = fed('\n' * MARK_BLOCK_CAPACITY)

        when:
        origins.discardBefore(offset)

        then:
        verifyAll {
            origins.@coordinates.size() == remaining
            origins.@baseOffset == baseOffset
        }

        where:
        offset || remaining | baseOffset
        255L   || 1         | 0
        256L   || 0         | 256
    }

    def "discardBefore removes whole leading mark blocks and advances the base to the last removed mark"() {
        given:
        def origins = fed('\n' * 1000)

        when:
        origins.discardBefore(600L)

        then:
        verifyAll {
            origins.@coordinates.size() == 2
            origins.@baseOffset == 512
            origins.@baseLine == 513
            origins.@baseColumn == 1
        }
    }

    def "positions at or after the discard offset stay exact after whole blocks are discarded"() {
        given:
        def text = randomText(3000, ['a', '\n', '\r', EMOJI, ' '])
        def origins = fed(text)
        def expected = expectedPositions(text)

        when:
        origins.discardBefore(discardOffset)

        then:
        verifyAll {
            origins.@coordinates.size() < blocksBefore
            (discardOffset..text.length()).every { origins.position(it) == expected[it] }
        }

        where:
        discardOffset << [1200L, 2000L]
        blocksBefore = 100
    }

    def "discardBefore keeps #remaining of the whitespace blocks of #scenario at offset #offset"() {
        given:
        def origins = fed(text)
        assert origins.@whitespace.size() == blocksBefore

        when:
        origins.discardBefore(offset)

        then:
        origins.@whitespace.size() == remaining

        where:
        scenario                       | text                                | blocksBefore | offset || remaining
        'three blocks, last not full'  | 'a ' * 600                          | 3            | 511L   || 3
        'three blocks, last not full'  | 'a ' * 600                          | 3            | 512L   || 2
        'three blocks, last not full'  | 'a ' * 600                          | 3            | 1023L  || 2
        'three blocks, last not full'  | 'a ' * 600                          | 3            | 1024L  || 1
        'three blocks, last not full'  | 'a ' * 600                          | 3            | 5000L  || 1
        'one full block'               | 'a ' * MARK_BLOCK_CAPACITY + 'a'    | 1            | 511L   || 1
        'one full block'               | 'a ' * MARK_BLOCK_CAPACITY + 'a'    | 1            | 512L   || 0
    }

    def "discardBefore leaves the last end offset of the second whitespace block at the first interval not yet past the offset"() {
        given:
        def origins = fed('a ' * 600)

        when:
        origins.discardBefore(900L)

        then:
        origins.@whitespace.element().@endOffsets[origins.@whitespace.element().@size - 1] == 1024
    }

    def "firstNonWhitespaceFrom stays exact at and after the discard offset"() {
        given:
        def text = 'a ' * 600
        def origins = fed(text)

        when:
        origins.discardBefore(900L)

        then:
        (900L..1199L).every { origins.firstNonWhitespaceFrom(it) == (it % 2 == 1 ? it + 1 : it) }
    }

    def "quotedFault and firstQuotedFaultBefore report a fault at its UTF-16 offset after a supplementary character"() {
        given:
        def origins = fed('"' + EMOJI + '\\ud800"')

        expect:
        verifyAll {
            origins.quotedFault(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 3L)
            origins.firstQuotedFaultBefore(3L) == null
            origins.firstQuotedFaultBefore(4L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 3L)
        }
    }

    def "endDecodedInput resolves a pending high surrogate of the open string"() {
        given:
        def origins = fed('"a\\ud800')
        assert origins.quotedFault(0L) == null

        when:
        origins.endDecodedInput()

        then:
        origins.quotedFault(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 2L)
    }

    def "discardBefore also drops the closed fault whose opening quote precedes the offset"() {
        given:
        def origins = fed('"\\ud800" ')
        assert origins.quotedFault(0L) != null

        when:
        origins.discardBefore(1L)

        then:
        verifyAll {
            origins.@quotes.@quotedFaults.isEmpty()
            origins.quotedFault(0L) == null
        }
    }

    def "clear releases every retained record"() {
        given:
        def origins = fed('"\\ud800" ' + '\n' * 300 + ' "\\ud800')

        when:
        origins.clear()

        then:
        verifyAll {
            origins.@coordinates.isEmpty()
            origins.@whitespace.isEmpty()
            origins.@quotes.@quotedFaults.isEmpty()
            origins.@quotes.@activeFault == null
            origins.quotedFault(0L) == null
        }
    }
}
