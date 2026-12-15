package org.libprunus.file.fixture

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

final class NestedHeaderPackages {
    private static final int LOCAL_OFFSET_FIELD = 42
    private static final int CENTRAL_NAME_FIELD = 46
    private static final int END_RECORD_LENGTH = 22
    private static final int END_RECORD_DIRECTORY_OFFSET_FIELD = 16

    static byte[] carryingCopy(Map<String, byte[]> declaredParts, String name) {
        archiveWithCarriedCopy(declaredParts, name, false)
    }

    static byte[] pointingAtCarriedCopy(Map<String, byte[]> declaredParts, String name) {
        archiveWithCarriedCopy(declaredParts, name, true)
    }

    private static byte[] archiveWithCarriedCopy(Map<String, byte[]> declaredParts, String name, boolean pointAtCopy) {
        Map<String, byte[]> parts = OfficeFileFixtures.withDefaultType(new LinkedHashMap<>(declaredParts),
                'bin', 'application/octet-stream')
        byte[] copy = localEntry(name, parts[name])
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        int copyOffset = new ZipOutputStream(output).withCloseable { zip ->
            parts.findAll { partName, content -> partName != name }.each { partName, content -> deflated(zip, partName, content) }
            ZipEntry carrier = OfficeFileFixtures.zipEntry('carrier.bin')
            def checksum = new CRC32()
            checksum.update(copy)
            carrier.method = ZipEntry.STORED
            carrier.size = copy.length
            carrier.compressedSize = copy.length
            carrier.crc = checksum.value
            zip.putNextEntry(carrier)
            int offset = output.size()
            zip.write(copy)
            zip.closeEntry()
            deflated(zip, name, parts[name])
            offset
        }
        byte[] bytes = output.toByteArray()
        if (pointAtCopy) {
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(centralHeader(bytes, name) + LOCAL_OFFSET_FIELD, copyOffset)
        }
        bytes
    }

    static byte[] withBytesBeforeDirectory(byte[] archive, byte[] inserted) {
        int directory = OfficeCandidateFixtures.centralOffset(archive)
        byte[] bytes = new byte[archive.length + inserted.length]
        System.arraycopy(archive, 0, bytes, 0, directory)
        System.arraycopy(inserted, 0, bytes, directory, inserted.length)
        System.arraycopy(archive, directory, bytes, directory + inserted.length, archive.length - directory)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(bytes.length - END_RECORD_LENGTH + END_RECORD_DIRECTORY_OFFSET_FIELD, directory + inserted.length)
        bytes
    }

    private static void deflated(ZipOutputStream zip, String name, byte[] content) {
        zip.putNextEntry(OfficeFileFixtures.zipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }

    private static byte[] localEntry(String name, byte[] content) {
        byte[] single = OfficeFileFixtures.zip([(name): content])
        Arrays.copyOf(single, OfficeCandidateFixtures.centralOffset(single))
    }

    private static int centralHeader(byte[] bytes, String name) {
        def buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        int offset = OfficeCandidateFixtures.centralOffset(bytes)
        while (buffer.getInt(offset) == 0x02014b50) {
            int nameLength = Short.toUnsignedInt(buffer.getShort(offset + 28))
            if (new String(bytes, offset + CENTRAL_NAME_FIELD, nameLength, StandardCharsets.UTF_8) == name) return offset
            offset += CENTRAL_NAME_FIELD + nameLength + Short.toUnsignedInt(buffer.getShort(offset + 30)) + Short.toUnsignedInt(buffer.getShort(offset + 32))
        }
        throw new IllegalArgumentException("No central directory entry for ${name}")
    }
}
