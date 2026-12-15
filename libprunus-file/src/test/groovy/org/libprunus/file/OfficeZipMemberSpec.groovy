package org.libprunus.file

import java.util.zip.ZipEntry
import org.apache.commons.compress.archivers.zip.GeneralPurposeBit
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import spock.lang.Specification

class OfficeZipMemberSpec extends Specification {
    private static final int UNSUPPORTED_METHOD = 12
    private static final int DATA_DESCRIPTOR_FLAG = 0x0008
    private static final int ENCRYPTION_FLAG = 0x0001
    private static final int DEFLATE_OPTION_FLAGS = 0x0006
    private static final int UTF8_FLAG = 0x0800
    private static final int STORED_FORBIDDEN_OPTION_FLAG = 0x0002
    private static final int ALL_ALLOWED_FLAGS = DATA_DESCRIPTOR_FLAG | DEFLATE_OPTION_FLAGS | UTF8_FLAG

    private static ZipArchiveEntry entry(int method, int flags) {
        def entry = new ZipArchiveEntry('a.xml')
        entry.method = method
        entry.rawFlag = flags
        entry.generalPurposeBit = GeneralPurposeBit.parse([(byte) (flags & 0xff), (byte) (flags >> 8)] as byte[], 0)
        entry
    }

    private static OfficeZipMember supported(ZipArchiveEntry entry) {
        OfficeZipMember.supported(entry, new GeneralPurposeBit(), new byte[Short.BYTES])
    }

    private static OfficePackageRefusal refusalOf(Closure body) {
        try {
            body.call()
            null
        } catch (OfficePackageAbort stopped) {
            ((OfficePackageInspection.Rejected) stopped.result()).reason()
        }
    }

    def "a member that is not stored or deflated, or that carries a flag its method forbids, is refused as inconsistent"() {
        expect:
        refusalOf { supported(entry(method, flags)) } == OfficePackageRefusal.INCONSISTENT_ENTRY

        where:
        method                  | flags
        UNSUPPORTED_METHOD      | 0
        ZipEntry.STORED         | DATA_DESCRIPTOR_FLAG
        ZipEntry.STORED         | STORED_FORBIDDEN_OPTION_FLAG
        ZipEntry.DEFLATED       | ENCRYPTION_FLAG
    }

    def "a stored or deflated member with the flags its method allows is supported with its compression"() {
        given:
        def member = supported(entry(method, flags))

        expect:
        verifyAll {
            member.compression() == compression
            member.entry().method == method
        }

        where:
        method            | flags                                      || compression
        ZipEntry.STORED   | 0                                          || OfficeZipMember.Compression.STORED
        ZipEntry.STORED   | UTF8_FLAG                                  || OfficeZipMember.Compression.STORED
        ZipEntry.DEFLATED | DATA_DESCRIPTOR_FLAG                       || OfficeZipMember.Compression.DEFLATED
        ZipEntry.DEFLATED | DEFLATE_OPTION_FLAGS                        || OfficeZipMember.Compression.DEFLATED
        ZipEntry.DEFLATED | UTF8_FLAG                                  || OfficeZipMember.Compression.DEFLATED
        ZipEntry.DEFLATED | ALL_ALLOWED_FLAGS || OfficeZipMember.Compression.DEFLATED
    }
}
