package org.libprunus.file

import spock.lang.Specification

class PdfFileDetectorSpec extends Specification {
    def "only the PDF whitespace characters count as whitespace"() {
        when:
        boolean actual = PdfFileDetector.whitespace(value)

        then:
        actual == expected

        where:
        value || expected
        0     || true
        9     || true
        10    || true
        12    || true
        13    || true
        32    || true
        -1    || false
        1     || false
        8     || false
        11    || false
        14    || false
        31    || false
        33    || false
        255   || false
    }
}
