package org.libprunus.json

import spock.lang.Specification

class JsonUnicodeSpec extends Specification {

    def "the code point #codePoint is classified as #expected"() {
        expect:
        JsonUnicode.fault(codePoint) == expected

        where:
        codePoint || expected
        0x0000    || null
        0xD7FF    || null
        0xD800    || JsonUnicode.Fault.UNPAIRED_SURROGATE
        0xDBFF    || JsonUnicode.Fault.UNPAIRED_SURROGATE
        0xDC00    || JsonUnicode.Fault.UNPAIRED_SURROGATE
        0xDFFF    || JsonUnicode.Fault.UNPAIRED_SURROGATE
        0xE000    || null
        0xFDCF    || null
        0xFDD0    || JsonUnicode.Fault.NONCHARACTER
        0xFDEF    || JsonUnicode.Fault.NONCHARACTER
        0xFDF0    || null
        0xFFFD    || null
        0xFFFE    || JsonUnicode.Fault.NONCHARACTER
        0xFFFF    || JsonUnicode.Fault.NONCHARACTER
        0x10000   || null
        0x1FFFD   || null
        0x1FFFE   || JsonUnicode.Fault.NONCHARACTER
        0x2FFFF   || JsonUnicode.Fault.NONCHARACTER
        0x10FFFD  || null
        0x10FFFF  || JsonUnicode.Fault.NONCHARACTER
    }

    def "each fault kind maps to its own failure"() {
        expect:
        verifyAll {
            JsonUnicode.Fault.UNPAIRED_SURROGATE.kind() == JsonFailure.UNPAIRED_SURROGATE
            JsonUnicode.Fault.NONCHARACTER.kind() == JsonFailure.NONCHARACTER
        }
    }
}
