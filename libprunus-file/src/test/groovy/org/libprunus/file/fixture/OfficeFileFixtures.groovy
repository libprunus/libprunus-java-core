package org.libprunus.file.fixture

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

final class OfficeFileFixtures {
    enum Format { WORD, SPREADSHEET, PRESENTATION }
    enum EndRecordComment { EMPTY_DIRECTORY, EXTENDED_DIRECTORY }
    enum MiniLayout { CONTIGUOUS, SCATTERED }
    enum Protection { MARKER_ONLY, PASSWORD, CERTIFICATE, RIGHTS_MANAGED }
    enum ExtendedDamage {
        LOCATOR_SIGNATURE, RECORD_OFFSET, RECORD_LENGTH, MEMBER_COUNT, CENTRAL_OFFSET,
        EXTRA_LENGTH, LOCAL_OFFSET, NEGATIVE_EXPANDED_SIZE, MISSING_EXTRA
    }
    static final int END = -2
    static final int FREE = -1
    private static final int END_RECORD_LENGTH = 22
    private static final int ZIP64_LOCATOR_LENGTH = 20
    private static final int ZIP64_RECORD_LENGTH = 56
    private static final int LOCATOR_RECORD_OFFSET_FIELD = 8
    private static final int RECORD_SIZE_FIELD = 4
    private static final int RECORD_MEMBER_COUNT_FIELD = 32
    private static final int RECORD_CENTRAL_OFFSET_FIELD = 48
    private static final int CENTRAL_HEADER_LENGTH = 46
    private static final int CENTRAL_NAME_LENGTH_FIELD = 28
    private static final int CENTRAL_EXTRA_LENGTH_FIELD = 30
    private static final int EXTRA_EXPANDED_SIZE_FIELD = 4
    private static final int EXTRA_LOCAL_OFFSET_FIELD = 20
    private static final long IMPOSSIBLE_MEMBER_COUNT = 4000000000L
    private static final LocalDateTime ZIP_ENTRY_TIME = LocalDateTime.of(2000, 1, 1, 0, 0)

    static Map<String, byte[]> parts(Format format, boolean strict = false) {
        String directory
        String root
        String namespace
        String contentType
        switch (format) {
            case Format.WORD:
                directory = 'letters'
                root = 'document'
                namespace = strict ? 'http://purl.oclc.org/ooxml/wordprocessingml/main' : 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'
                contentType = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml'
                break
            case Format.SPREADSHEET:
                directory = 'sheets'
                root = 'workbook'
                namespace = strict ? 'http://purl.oclc.org/ooxml/spreadsheetml/main' : 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
                contentType = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml'
                break
            case Format.PRESENTATION:
                directory = 'slides'
                root = 'presentation'
                namespace = strict ? 'http://purl.oclc.org/ooxml/presentationml/main' : 'http://schemas.openxmlformats.org/presentationml/2006/main'
                contentType = 'application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml'
                break
        }
        String relationship = strict ? 'http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument' : 'http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument'
        [
            '[Content_Types].xml': utf8("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/${directory}/main.xml\" ContentType=\"${contentType}\"/></Types>"),
            '_rels/.rels': utf8("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"opening\" Type=\"${relationship}\" Target=\"${directory}/main.xml\"/></Relationships>"),
            ("${directory}/main.xml".toString()): utf8("<${root} xmlns=\"${namespace}\"/>")
        ]
    }

    static byte[] zip(Map<String, byte[]> parts, String comment = '') {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new ZipOutputStream(output).withCloseable { zip ->
            zip.setComment(comment)
            parts.each { name, content ->
                def entry = zipEntry(name)
                if (name.endsWith('/') && content.length == 0) {
                    entry.method = ZipEntry.STORED
                    entry.size = 0
                    entry.compressedSize = 0
                    entry.crc = 0
                }
                zip.putNextEntry(entry)
                zip.write(content)
                zip.closeEntry()
            }
        }
        output.toByteArray()
    }

    static ZipEntry zipEntry(String name) {
        def entry = new ZipEntry(name)
        entry.setTimeLocal(ZIP_ENTRY_TIME)
        entry
    }

    static Map<String, byte[]> defaultContentTypeParts(Format format, boolean strict = false) {
        def content = parts(format, strict)
        String types = new String(content['[Content_Types].xml'], StandardCharsets.UTF_8)
        content['[Content_Types].xml'] = utf8(types.replaceFirst('<Override PartName="[^"]+"', '<Default Extension="xml"'))
        content
    }

    static Map<String, byte[]> withDefaultType(Map<String, byte[]> parts, String extension, String contentType) {
        String types = new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
        parts['[Content_Types].xml'] = utf8(types.replace('</Types>',
                "<Default Extension=\"${extension}\" ContentType=\"${contentType}\"/></Types>"))
        parts
    }

    static byte[] zipWithEndRecordComment(Map<String, byte[]> parts, EndRecordComment comment) {
        byte[] ordinary = zip(parts)
        byte[] bytes = Arrays.copyOf(ordinary, ordinary.length + 22)
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        int ending = ordinary.length - 22
        buffer.putShort(ending + 20, (short) 22)
        buffer.putInt(ordinary.length, 0x06054b50)
        switch (comment) {
            case EndRecordComment.EMPTY_DIRECTORY -> { }
            case EndRecordComment.EXTENDED_DIRECTORY -> {
                int central = buffer.getInt(ending + 16)
                buffer.putShort(ordinary.length + 8, (short) parts.size())
                buffer.putShort(ordinary.length + 10, (short) parts.size())
                buffer.putInt(ordinary.length + 12, ordinary.length - central)
                buffer.putInt(ordinary.length + 16, central)
            }
        }
        bytes
    }

    static byte[] zip64(Map<String, byte[]> parts) {
        byte[] ordinary = zip(parts)
        ByteBuffer source = ByteBuffer.wrap(ordinary).order(ByteOrder.LITTLE_ENDIAN)
        int ending = ordinary.length - 22
        int centralOffset = source.getInt(ending + 16)
        ByteArrayOutputStream central = new ByteArrayOutputStream()
        int offset = centralOffset
        while (offset < ending) {
            int nameLength = Short.toUnsignedInt(source.getShort(offset + 28))
            int extraLength = Short.toUnsignedInt(source.getShort(offset + 30))
            int commentLength = Short.toUnsignedInt(source.getShort(offset + 32))
            byte[] header = Arrays.copyOfRange(ordinary, offset, offset + 46)
            ByteBuffer updated = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            updated.putShort(6, (short) 45)
            updated.putShort(30, (short) (extraLength + 28))
            updated.putInt(20, -1)
            updated.putInt(24, -1)
            updated.putInt(42, -1)
            central.write(header)
            central.write(ordinary, offset + 46, nameLength + extraLength)
            ByteBuffer extra = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
            extra.putShort((short) 1).putShort((short) 24)
            extra.putLong(Integer.toUnsignedLong(source.getInt(offset + 24)))
            extra.putLong(Integer.toUnsignedLong(source.getInt(offset + 20)))
            extra.putLong(Integer.toUnsignedLong(source.getInt(offset + 42)))
            central.write(extra.array())
            central.write(ordinary, offset + 46 + nameLength + extraLength, commentLength)
            offset += 46 + nameLength + extraLength + commentLength
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        output.write(ordinary, 0, centralOffset)
        output.write(central.toByteArray())
        long extendedOffset = output.size()
        ByteBuffer ending64 = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        ending64.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45)
        ending64.putInt(0).putInt(0).putLong(parts.size()).putLong(parts.size())
        ending64.putLong(central.size()).putLong(centralOffset)
        output.write(ending64.array())
        ByteBuffer locator = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        locator.putInt(0x07064b50).putInt(0).putLong(extendedOffset).putInt(1)
        output.write(locator.array())
        byte[] end = Arrays.copyOfRange(ordinary, ending, ordinary.length)
        ByteBuffer terminal = ByteBuffer.wrap(end).order(ByteOrder.LITTLE_ENDIAN)
        terminal.putShort(8, (short) -1).putShort(10, (short) -1).putInt(12, -1).putInt(16, -1)
        output.write(end)
        output.toByteArray()
    }

    static byte[] damagedExtended(ExtendedDamage damage) {
        byte[] bytes = zip64(parts(Format.WORD))
        def buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        int ending = bytes.length - END_RECORD_LENGTH
        int locator = ending - ZIP64_LOCATOR_LENGTH
        int record = locator - ZIP64_RECORD_LENGTH
        int directoryOffset = (int) buffer.getLong(record + RECORD_CENTRAL_OFFSET_FIELD)
        int extra = directoryOffset + CENTRAL_HEADER_LENGTH
                + Short.toUnsignedInt(buffer.getShort(directoryOffset + CENTRAL_NAME_LENGTH_FIELD))
        switch (damage) {
            case ExtendedDamage.LOCATOR_SIGNATURE -> { buffer.putInt(locator, 0) }
            case ExtendedDamage.RECORD_OFFSET -> { buffer.putLong(locator + LOCATOR_RECORD_OFFSET_FIELD, Long.MAX_VALUE) }
            case ExtendedDamage.RECORD_LENGTH -> { buffer.putLong(record + RECORD_SIZE_FIELD, Long.MAX_VALUE) }
            case ExtendedDamage.MEMBER_COUNT -> { buffer.putLong(record + RECORD_MEMBER_COUNT_FIELD, IMPOSSIBLE_MEMBER_COUNT) }
            case ExtendedDamage.CENTRAL_OFFSET -> { buffer.putLong(record + RECORD_CENTRAL_OFFSET_FIELD, -1) }
            case ExtendedDamage.EXTRA_LENGTH -> { buffer.putShort(directoryOffset + CENTRAL_EXTRA_LENGTH_FIELD, (short) 1) }
            case ExtendedDamage.LOCAL_OFFSET -> { buffer.putLong(extra + EXTRA_LOCAL_OFFSET_FIELD, Long.MAX_VALUE) }
            case ExtendedDamage.NEGATIVE_EXPANDED_SIZE -> { buffer.putLong(extra + EXTRA_EXPANDED_SIZE_FIELD, -1) }
            case ExtendedDamage.MISSING_EXTRA -> { buffer.putShort(extra, (short) 2) }
        }
        bytes
    }

    static byte[] compound(int version = 3, boolean miniature = true,
                           Protection protection = Protection.MARKER_ONLY) {
        int sectorSize = version == 3 ? 512 : 4096
        int streamSectors = miniature ? 1 : (int) (4096 / sectorSize)
        int sectorCount = miniature ? 4 : 2 + streamSectors
        byte[] bytes = new byte[(sectorCount + 1) * sectorSize]
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putLong(0, Long.parseUnsignedLong('e11ab1a1e011cfd0', 16))
        buffer.putShort(24, (short) 0x3e)
        buffer.putShort(26, (short) version)
        buffer.putShort(28, (short) 0xfffe)
        buffer.putShort(30, (short) (version == 3 ? 9 : 12))
        buffer.putShort(32, (short) 6)
        buffer.putInt(40, version == 3 ? 0 : 1)
        buffer.putInt(44, 1)
        buffer.putInt(48, 1)
        buffer.putInt(56, 4096)
        buffer.putInt(60, miniature ? 2 : END)
        buffer.putInt(64, miniature ? 1 : 0)
        buffer.putInt(68, END)
        for (int index = 0; index < 109; index++) buffer.putInt(76 + index * 4, index == 0 ? 0 : FREE)
        for (int index = 0; index < sectorSize / 4; index++) buffer.putInt(sectorSize + index * 4, FREE)
        buffer.putInt(sectorSize, -3)
        buffer.putInt(sectorSize + 4, END)
        if (miniature) {
            buffer.putInt(sectorSize + 8, END)
            buffer.putInt(sectorSize + 12, END)
            for (int index = 0; index < sectorSize / 4; index++) buffer.putInt(3 * sectorSize + index * 4, FREE)
            buffer.putInt(3 * sectorSize, END)
        } else {
            for (int index = 2; index < sectorCount; index++) buffer.putInt(sectorSize + index * 4, index + 1 == sectorCount ? END : index + 1)
        }
        entry(bytes, 2 * sectorSize, 'Root Entry', 5, miniature ? 3 : END, miniature ? 64 : 0)
        buffer.putInt(2 * sectorSize + 76, 1)
        entry(bytes, 2 * sectorSize + 128, 'EncryptedPackage', 2, miniature ? 0 : 2, miniature ? 32 : 4096)
        String metadata = switch (protection) {
            case Protection.MARKER_ONLY -> null
            case Protection.PASSWORD -> 'EncryptionInfo'
            case Protection.CERTIFICATE -> 'CertificateEnvelope'
            case Protection.RIGHTS_MANAGED -> 'DataSpaces'
        }
        if (metadata != null) {
            entry(bytes, 2 * sectorSize + 256, metadata, 2, END, 0)
            int comparison = compareNames(metadata, 'EncryptedPackage')
            buffer.putInt(2 * sectorSize + 128 + (comparison < 0 ? 68 : 72), 2)
        }
        byte[] title = utf8('Quarterly review')
        System.arraycopy(title, 0, bytes, (miniature ? 4 : 3) * sectorSize, title.length)
        bytes
    }

    static byte[] miniCompound(MiniLayout layout) {
        byte[] bytes = compound(4, true)
        def buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putLong(8192 + 120, 4096)
        buffer.putLong(8192 + 128 + 120, 2048)
        List<Integer> order = switch (layout) {
            case MiniLayout.CONTIGUOUS -> (0..<32).toList()
            case MiniLayout.SCATTERED -> (0..<8).collectMany { offset -> [offset, offset + 16, offset + 32, offset + 48] }
        }
        order.eachWithIndex { sector, index ->
            buffer.putInt(12288 + sector * 4, index + 1 == order.size() ? END : order[index + 1])
        }
        bytes
    }

    static byte[] nonContiguousCompound() {
        byte[] bytes = compound(3, false)
        List<Integer> order = [2, 4, 6, 8, 3, 5, 7, 9]
        order.eachWithIndex { sector, index -> putLittleEndianInt(bytes, 512 + sector * 4,
                index + 1 == order.size() ? END : order[index + 1]) }
        bytes
    }

    static byte[] extendedCompound() {
        int sectorSize = 512
        byte[] bytes = new byte[115 * sectorSize]
        byte[] ordinary = compound()
        System.arraycopy(ordinary, 0, bytes, 0, 512)
        putLittleEndianInt(bytes, 44, 110)
        putLittleEndianInt(bytes, 48, 111)
        putLittleEndianInt(bytes, 60, 112)
        putLittleEndianInt(bytes, 68, 110)
        putLittleEndianInt(bytes, 72, 1)
        for (int index = 0; index < 109; index++) putLittleEndianInt(bytes, 76 + index * 4, index)
        for (int table = 0; table < 110; table++) {
            for (int index = 0; index < 128; index++) putLittleEndianInt(bytes, (table + 1) * sectorSize + index * 4, FREE)
        }
        for (int index = 0; index < 110; index++) putLittleEndianInt(bytes, sectorSize + index * 4, -3)
        putLittleEndianInt(bytes, sectorSize + 110 * 4, -4)
        for (int index = 111; index < 114; index++) putLittleEndianInt(bytes, sectorSize + index * 4, END)
        for (int index = 0; index < 128; index++) putLittleEndianInt(bytes, 111 * sectorSize + index * 4, FREE)
        putLittleEndianInt(bytes, 111 * sectorSize, 109)
        putLittleEndianInt(bytes, 111 * sectorSize + 127 * 4, END)
        System.arraycopy(ordinary, 2 * sectorSize, bytes, 112 * sectorSize, sectorSize)
        putLittleEndianInt(bytes, 112 * sectorSize + 116, 113)
        System.arraycopy(ordinary, 3 * sectorSize, bytes, 113 * sectorSize, sectorSize)
        System.arraycopy(ordinary, 4 * sectorSize, bytes, 114 * sectorSize, sectorSize)
        bytes
    }

    static void entry(byte[] bytes, int offset, String name, int kind, int start, long size) {
        Arrays.fill(bytes, offset, offset + 128, (byte) 0)
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        byte[] encoded = name.getBytes(StandardCharsets.UTF_16LE)
        System.arraycopy(encoded, 0, bytes, offset, encoded.length)
        buffer.putShort(offset + 64, (short) (encoded.length + 2))
        bytes[offset + 66] = (byte) kind
        bytes[offset + 67] = 1
        buffer.putInt(offset + 68, FREE)
        buffer.putInt(offset + 72, FREE)
        buffer.putInt(offset + 76, FREE)
        buffer.putInt(offset + 116, start)
        buffer.putLong(offset + 120, size)
    }

    static void putLittleEndianInt(byte[] bytes, int offset, int value) {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value)
    }

    private static int compareNames(String left, String right) {
        int size = left.length() <=> right.length()
        size != 0 ? size : left.toUpperCase(Locale.ROOT) <=> right.toUpperCase(Locale.ROOT)
    }

    static byte[] utf8(String text) { text.getBytes(StandardCharsets.UTF_8) }
}
