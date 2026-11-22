package org.libprunus.crypto.zip.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import java.nio.ByteBuffer
import java.nio.ByteOrder
import net.lingala.zip4j.model.FileHeader

final class ZipRaw {

    static final int LOCAL_HEADER_FIXED_SIZE = 30
    // Offsets of the APPNOTE 4.3.7 local file header fields and the 4.3.9 data descriptor fields.
    private static final int LOCAL_VERSION_NEEDED_OFFSET = 4
    private static final int LOCAL_FLAGS_OFFSET = 6
    private static final int LOCAL_COMPRESSION_METHOD_OFFSET = 8
    private static final int LOCAL_LAST_MODIFIED_TIME_OFFSET = 10
    private static final int LOCAL_CRC32_OFFSET = 14
    private static final int LOCAL_COMPRESSED_SIZE_OFFSET = 18
    private static final int LOCAL_UNCOMPRESSED_SIZE_OFFSET = 22
    private static final int LOCAL_FILE_NAME_LENGTH_OFFSET = 26
    private static final int LOCAL_EXTRA_FIELD_LENGTH_OFFSET = 28
    private static final int DESCRIPTOR_CRC32_OFFSET = 4
    private static final int DESCRIPTOR_COMPRESSED_SIZE_OFFSET = 8
    private static final int DESCRIPTOR_UNCOMPRESSED_SIZE_OFFSET = 16
    private static final int EXTRA_HEADER_ID_OFFSET = 0
    private static final int EXTRA_HEADER_SIZE_OFFSET = 2
    private static final int EXTRA_HEADER_BYTES = 4
    static final int DESCRIPTOR_SIZE = 24
    static final int DESCRIPTOR_SIGNATURE = 0x08074b50
    static final int ZIP64_EXTRA_ID = 0x0001
    static final int AES_EXTRA_ID = 0x9901
    static final int AES_SALT_LENGTH = 16
    static final int AES_VERIFIER_BYTES = 2
    static final int AES_AUTHENTICATION_CODE_BYTES = 10
    static final int AES_FRAMING_BYTES = AES_SALT_LENGTH + AES_VERIFIER_BYTES + AES_AUTHENTICATION_CODE_BYTES
    static final int ZIP_CRYPTO_HEADER_BYTES = 12
    static final int AES_PBKDF2_ITERATIONS = 1000
    static final int AES_KEY_BYTES = 32
    static final int AES_DERIVED_BYTES = 2 * AES_KEY_BYTES + AES_VERIFIER_BYTES
    static final int AES_VERIFIER_OFFSET = 2 * AES_KEY_BYTES
    static final int CLASSIC_END_SIZE = 22
    static final int ZIP64_LOCATOR_SIZE = 20
    static final int ZIP64_LOCATOR_SIGNATURE = 0x07064b50
    static final int END_SIGNATURE = 0x06054b50
    static final int ALL_ONES_ENTRY_COUNT = 0xFFFF

    private static final int CENTRAL_HEADER_FIXED_SIZE = 46
    private static final int CENTRAL_NAME_LENGTH_OFFSET = 28
    private static final int CENTRAL_EXTRA_LENGTH_OFFSET = 30
    private static final int CENTRAL_COMMENT_LENGTH_OFFSET = 32
    private static final int END_ENTRY_COUNT_OFFSET = 10
    private static final int END_CENTRAL_OFFSET_OFFSET = 16

    static List<RawEntry> entriesOf(byte[] archive, List<FileHeader> headers) {
        def buffer = littleEndian(archive)
        int centralStart = centralDirectoryStart(archive)
        def entries = new ArrayList<RawEntry>()
        headers.eachWithIndex { header, index ->
            int offset = (int) header.offsetLocalHeader
            int end = index + 1 < headers.size() ? (int) headers[index + 1].offsetLocalHeader : centralStart
            int nameLength = unsigned16(buffer, offset + LOCAL_FILE_NAME_LENGTH_OFFSET)
            int extraStart = offset + LOCAL_HEADER_FIXED_SIZE + nameLength
            int dataStart = extraStart + unsigned16(buffer, offset + LOCAL_EXTRA_FIELD_LENGTH_OFFSET)
            int descriptorStart = end - DESCRIPTOR_SIZE
            entries << new RawEntry(
                    name: new String(archive, offset + LOCAL_HEADER_FIXED_SIZE, nameLength, UTF_8),
                    localVersionNeeded: unsigned16(buffer, offset + LOCAL_VERSION_NEEDED_OFFSET),
                    localFlags: unsigned16(buffer, offset + LOCAL_FLAGS_OFFSET),
                    localMethod: unsigned16(buffer, offset + LOCAL_COMPRESSION_METHOD_OFFSET),
                    localTime: unsigned16(buffer, offset + LOCAL_LAST_MODIFIED_TIME_OFFSET),
                    localCrc: unsigned32(buffer, offset + LOCAL_CRC32_OFFSET),
                    localCompressedSize: unsigned32(buffer, offset + LOCAL_COMPRESSED_SIZE_OFFSET),
                    localUncompressedSize: unsigned32(buffer, offset + LOCAL_UNCOMPRESSED_SIZE_OFFSET),
                    extras: extrasOf(archive, buffer, extraStart, dataStart),
                    dataStart: dataStart,
                    dataLength: descriptorStart - dataStart,
                    descriptorSignature: buffer.getInt(descriptorStart),
                    descriptorCrc: unsigned32(buffer, descriptorStart + DESCRIPTOR_CRC32_OFFSET),
                    descriptorCompressedSize: buffer.getLong(descriptorStart + DESCRIPTOR_COMPRESSED_SIZE_OFFSET),
                    descriptorUncompressedSize: buffer.getLong(descriptorStart + DESCRIPTOR_UNCOMPRESSED_SIZE_OFFSET))
        }
        entries
    }

    static List<List<Integer>> centralExtraIds(byte[] archive) {
        def buffer = littleEndian(archive)
        int cursor = centralDirectoryStart(archive)
        def ids = new ArrayList<List<Integer>>()
        classicEntryCount(archive).times {
            int nameLength = unsigned16(buffer, cursor + CENTRAL_NAME_LENGTH_OFFSET)
            int extraLength = unsigned16(buffer, cursor + CENTRAL_EXTRA_LENGTH_OFFSET)
            int extraStart = cursor + CENTRAL_HEADER_FIXED_SIZE + nameLength
            ids << new ArrayList<Integer>(extrasOf(archive, buffer, extraStart, extraStart + extraLength).keySet())
            cursor = extraStart + extraLength + unsigned16(buffer, cursor + CENTRAL_COMMENT_LENGTH_OFFSET)
        }
        ids
    }

    static byte[] saltOf(byte[] archive, RawEntry entry) {
        Arrays.copyOfRange(archive, entry.dataStart, entry.dataStart + AES_SALT_LENGTH)
    }

    static byte[] verifierOf(byte[] archive, RawEntry entry) {
        Arrays.copyOfRange(archive, entry.dataStart + AES_SALT_LENGTH, entry.dataStart + AES_SALT_LENGTH + AES_VERIFIER_BYTES)
    }

    static boolean hasZip64Locator(byte[] archive) {
        int position = archive.length - CLASSIC_END_SIZE - ZIP64_LOCATOR_SIZE
        position >= 0 && littleEndian(archive).getInt(position) == ZIP64_LOCATOR_SIGNATURE
    }

    static int classicEntryCount(byte[] archive) {
        assert littleEndian(archive).getInt(archive.length - CLASSIC_END_SIZE) == END_SIGNATURE
        unsigned16(littleEndian(archive), archive.length - CLASSIC_END_SIZE + END_ENTRY_COUNT_OFFSET)
    }

    private static int centralDirectoryStart(byte[] archive) {
        assert littleEndian(archive).getInt(archive.length - CLASSIC_END_SIZE) == END_SIGNATURE
        littleEndian(archive).getInt(archive.length - CLASSIC_END_SIZE + END_CENTRAL_OFFSET_OFFSET)
    }

    private static Map<Integer, byte[]> extrasOf(byte[] archive, ByteBuffer buffer, int start, int end) {
        def extras = new LinkedHashMap<Integer, byte[]>()
        int cursor = start
        while (cursor < end) {
            int size = unsigned16(buffer, cursor + EXTRA_HEADER_SIZE_OFFSET)
            extras[unsigned16(buffer, cursor + EXTRA_HEADER_ID_OFFSET)] =
                    Arrays.copyOfRange(archive, cursor + EXTRA_HEADER_BYTES, cursor + EXTRA_HEADER_BYTES + size)
            cursor += EXTRA_HEADER_BYTES + size
        }
        extras
    }

    static ByteBuffer littleEndian(byte[] archive) {
        ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN)
    }

    static int unsigned16(ByteBuffer buffer, int position) {
        buffer.getShort(position) & 0xFFFF
    }

    static long unsigned32(ByteBuffer buffer, int position) {
        buffer.getInt(position) & 0xFFFFFFFFL
    }
}
