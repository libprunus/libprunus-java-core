package org.libprunus.file

import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

final class OfficePackageMembers {
    static Map<String, OfficePackageArchive.Member> membersOf(byte[] bytes) {
        Map<String, OfficePackageArchive.Member> members = [:]
        new ZipInputStream(new ByteArrayInputStream(bytes)).withCloseable { zip ->
            ZipEntry entry
            while ((entry = zip.nextEntry) != null) {
                zip.readAllBytes()
                members[OfficePackageMetadata.key(entry.name)] =
                        new OfficePackageArchive.Member(entry.size, entry.compressedSize, entry.crc, entry.method)
            }
        }
        members
    }
}
