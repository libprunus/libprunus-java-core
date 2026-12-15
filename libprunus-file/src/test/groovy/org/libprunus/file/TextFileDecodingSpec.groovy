package org.libprunus.file

import spock.lang.Specification

class TextFileDecodingSpec extends Specification {
    def 'decodes a borrowed stream with a NUL and keeps the original line ending'() {
        given:
        def source = new ByteArrayInputStream([0xef, 0xbb, 0xbf, 65, 0, 13, 10] as byte[]) {
            @Override
            void close() {
                throw new AssertionError('The caller owns this stream')
            }
        }

        expect:
        TextFileDecoding.decode(source, 7L, 4, { false }) == new TextFileDecoding.Decoded('A\u0000\r\n')
    }
}
