package org.libprunus.crypto.zip

import static org.libprunus.crypto.zip.ZipEntryName.Refusal.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.crypto.zip.fixture.ZipTestValues.UNPAIRED_LOW_SURROGATE

import spock.lang.Specification

class ZipEntryNameSpec extends Specification {
    private static final String SUPPLEMENTARY_CHARACTER = '😀'
    private static final int SUPPLEMENTARY_BYTES = 4
    private static final int SMALL_BYTE_LIMIT = 3
    private static final String OVER_LIMIT_PREFIX = 'long'
    private static final int ZIP_NAME_BYTE_LIMIT = 65_535

    def "check reports #expected for a supplementary character under a #maximumBytes byte limit"() {
        when:
        def refusal = ZipEntryName.check(SUPPLEMENTARY_CHARACTER, maximumBytes)

        then:
        refusal == expected

        where:
        maximumBytes            || expected
        SUPPLEMENTARY_BYTES     || null
        SUPPLEMENTARY_BYTES - 1 || UTF8_LENGTH
    }

    def "check refuses an otherwise valid name containing #shape as malformed Unicode"() {
        given:
        String name = 'note' + surrogate + '.txt'

        when:
        def refusal = ZipEntryName.check(name, ZIP_NAME_BYTE_LIMIT)

        then:
        refusal == UNICODE

        where:
        shape                 | surrogate
        'a lone high unit'    | UNPAIRED_HIGH_SURROGATE
        'a lone low unit'     | UNPAIRED_LOW_SURROGATE
    }

    def "check returns #expected for #shape even after the caller limit is exceeded"() {
        given:
        String name = OVER_LIMIT_PREFIX + suffix

        when:
        def refusal = ZipEntryName.check(name, SMALL_BYTE_LIMIT)

        then:
        refusal == expected

        where:
        shape                               | suffix                         || expected
        'a lone high unit'                  | UNPAIRED_HIGH_SURROGATE        || UNICODE
        'a lone low unit'                   | UNPAIRED_LOW_SURROGATE         || UNICODE
        'an empty final segment'            | '/'                            || EMPTY_SEGMENT
        'a dot final segment'               | '/..'                          || DOT_SEGMENT
        'a backslash before a lone unit'    | '\\' + UNPAIRED_HIGH_SURROGATE || BACKSLASH
    }

    def "check gives a drive prefix precedence over the first later name fault"() {
        given:
        String name = 'd:' + UNPAIRED_HIGH_SURROGATE + '\\note'

        when:
        def refusal = ZipEntryName.check(name, SMALL_BYTE_LIMIT)

        then:
        refusal == DRIVE_LETTER
    }

    def "check clamps a larger caller limit to the ZIP field width"() {
        given:
        int callerLimit = ZIP_NAME_BYTE_LIMIT + 1
        String name = 'a' * callerLimit

        when:
        def refusal = ZipEntryName.check(name, callerLimit)

        then:
        refusal == UTF8_LENGTH
    }

    def "isForbiddenInSegment classifies #shape as #forbidden"() {
        when:
        boolean result = ZipEntryName.isForbiddenInSegment(codePoint)

        then:
        result == forbidden

        where:
        shape             | codePoint || forbidden
        'a slash'         | 0x002F    || true
        'a backslash'     | 0x005C    || true
        'a control'       | 0x009F    || true
        'a surrogate'     | 0xD800    || false
    }
}
