package org.libprunus.file

import java.nio.charset.CharacterCodingException
import spock.lang.Specification

class TextFileDetectorSpec extends Specification {
    def "the reader decodes UTF8 and consumes a leading byte order mark of a supported encoding"() {
        when:
        def text = TextFileDetector.reader(new ByteArrayInputStream(bytes as byte[])).text

        then:
        text == expected

        where:
        bytes                                       || expected
        []                                          || ''
        [65]                                        || 'A'
        [0xEF, 0xBB, 0xBF]                           || ''
        [0xEF, 0xBB, 0xBF, 0x41]                     || 'A'
        [0xFF, 0xFE]                                 || ''
        [0xFF, 0xFE, 0x41, 0x00]                     || 'A'
        [0xFE, 0xFF, 0x00, 0x41]                     || 'A'
        [0xFE, 0xFF]                                 || ''
    }

    def "a prefix that only partly resembles a byte order mark is decoded as UTF8 and refused as malformed"() {
        when:
        TextFileDetector.reader(new ByteArrayInputStream(bytes as byte[])).text

        then:
        thrown(CharacterCodingException)

        where:
        bytes << [[0xEF, 0xBB], [0xEF, 0xBB, 0x41], [0xEF, 0x41, 0x42], [0xFF, 0x41], [0xFE, 0x41], [0xFF], [0xFE]]
    }

    def "a single character read returns each decoded character in turn and then the end marker"() {
        given:
        def reader = TextFileDetector.reader(new ByteArrayInputStream('ab'.bytes))

        when:
        int first = reader.read()
        int second = reader.read()
        int ending = reader.read()

        then:
        verifyAll {
            first == 97
            second == 98
            ending == -1
        }
    }

    def "a single character read returns zero for NUL before the end marker"() {
        given:
        def reader = TextFileDetector.reader(new ByteArrayInputStream([97, 0] as byte[]))

        when:
        int first = reader.read()
        int nul = reader.read()
        int ending = reader.read()

        then:
        verifyAll {
            first == 97
            nul == 0
            ending == -1
        }
    }
}
