package org.libprunus.file

import spock.lang.Specification

class OfficeZipDescriptorSpec extends Specification {
    def "the four layouts are the narrow and ZIP64 forms with and without the leading signature, in declared order"() {
        expect:
        OfficeZipDescriptor.values().toList() == [OfficeZipDescriptor.NARROW, OfficeZipDescriptor.SIGNED_NARROW,
            OfficeZipDescriptor.ZIP64, OfficeZipDescriptor.SIGNED_ZIP64]
    }

    def "each layout reports its signature, its size width, its checksum offset and its total length"() {
        expect:
        verifyAll {
            layout.signed() == signed
            layout.zip64() == zip64
            layout.sizeWidth() == width
            layout.checksumOffset() == checksum
            layout.length() == length
        }

        where:
        layout                              | signed | zip64 | width | checksum | length
        OfficeZipDescriptor.NARROW          | false  | false | 4     | 0        | 12
        OfficeZipDescriptor.SIGNED_NARROW   | true   | false | 4     | 4        | 16
        OfficeZipDescriptor.ZIP64            | false  | true  | 8     | 0        | 20
        OfficeZipDescriptor.SIGNED_ZIP64     | true   | true  | 8     | 4        | 24
    }

    def "finds the layout of an exact gap length and none for any other length"() {
        expect:
        OfficeZipDescriptor.forLength(length) == layout

        where:
        length || layout
        12     || OfficeZipDescriptor.NARROW
        16     || OfficeZipDescriptor.SIGNED_NARROW
        20     || OfficeZipDescriptor.ZIP64
        24     || OfficeZipDescriptor.SIGNED_ZIP64
        0      || null
        11     || null
        13     || null
        15     || null
        17     || null
        19     || null
        21     || null
        23     || null
        25     || null
        -12    || null
        Long.MAX_VALUE || null
    }
}
