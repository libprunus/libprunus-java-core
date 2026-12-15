package org.libprunus.file;

import static org.libprunus.file.LittleEndian.unsignedInt;
import static org.libprunus.file.LittleEndian.unsignedShort;
import static org.libprunus.file.OfficePackageAbort.INCONSISTENT_ENTRY;
import static org.libprunus.file.OfficePackageAbort.require;
import static org.libprunus.file.OfficeZipDirectory.*;
import static org.libprunus.file.OfficeZipRecords.ZIP64_INT_SENTINEL;
import static org.libprunus.file.OfficeZipRecords.ZIP64_SHORT_SENTINEL;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipException;
import org.apache.commons.compress.archivers.zip.UnicodePathExtraField;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.jspecify.annotations.Nullable;

final class OfficeZipExtraFields {
    private static final int ZIP64_FIELD_ID = 1;
    private static final int UNICODE_PATH_FIELD_ID = UnicodePathExtraField.UPATH_ID.getValue();
    private static final int FIELD_HEADER_BYTES = 2 * Short.BYTES;
    private static final int LOCAL_COMPRESSED_SIZE_OFFSET = 18;
    private static final int LOCAL_EXPANDED_SIZE_OFFSET = 22;
    private static final int ZIP64_SIZES_BYTES = 2 * Long.BYTES;
    private static final int ZIP64_SIZES_AND_OFFSET_BYTES = ZIP64_SIZES_BYTES + Long.BYTES;
    private static final int ZIP64_ALL_VALUES_BYTES = ZIP64_SIZES_AND_OFFSET_BYTES + Integer.BYTES;

    private final CRC32 nameChecksum = new CRC32();
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
    private ByteBuffer data = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN);

    Fields read(FileInspectionInput input, long offset, int length) throws IOException {
        if (data.capacity() < length) data = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        input.readFully(offset, data.array(), 0, length);
        ByteBuffer zip64 = null;
        UnicodePathExtraField unicodePath = null;
        int fieldOffset = 0;
        while (fieldOffset < length) {
            require(length - fieldOffset >= FIELD_HEADER_BYTES, INCONSISTENT_ENTRY);
            int id = unsignedShort(data, fieldOffset);
            int size = unsignedShort(data, fieldOffset + Short.BYTES);
            int start = fieldOffset + FIELD_HEADER_BYTES;
            require(size <= length - start, INCONSISTENT_ENTRY);
            if (id == ZIP64_FIELD_ID) {
                require(zip64 == null, INCONSISTENT_ENTRY);
                zip64 = data.slice(start, size).order(ByteOrder.LITTLE_ENDIAN);
            } else if (id == UNICODE_PATH_FIELD_ID) {
                require(unicodePath == null, INCONSISTENT_ENTRY);
                unicodePath = readUnicodePath(start, size);
            }
            fieldOffset = start + size;
        }
        return new Fields(zip64, unicodePath);
    }

    private UnicodePathExtraField readUnicodePath(int offset, int length) {
        var field = new UnicodePathExtraField();
        try {
            field.parseFromLocalFileData(data.array(), offset, length);
            return field;
        } catch (ZipException malformed) {
            throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
        }
    }

    String decode(ByteBuffer bytes) {
        try {
            return decoder.decode(bytes).toString();
        } catch (CharacterCodingException invalid) {
            throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
        }
    }

    @Nullable
    String unicodeName(Fields fields, byte[] rawName) {
        var unicodePath = fields.unicodePath();
        if (unicodePath == null) return null;
        nameChecksum.reset();
        nameChecksum.update(rawName);
        if (unicodePath.getNameCRC32() != nameChecksum.getValue()) return null;
        return decode(ByteBuffer.wrap(unicodePath.getUnicodeName()));
    }

    record Fields(@Nullable ByteBuffer zip64, @Nullable UnicodePathExtraField unicodePath) {
        void verifyCentralSizes(ByteBuffer header, ZipArchiveEntry entry) {
            long size = unsignedInt(header, CENTRAL_EXPANDED_SIZE_OFFSET);
            long compressed = unsignedInt(header, CENTRAL_COMPRESSED_SIZE_OFFSET);
            long localHeaderOffset = unsignedInt(header, CENTRAL_LOCAL_HEADER_OFFSET);
            long disk = unsignedShort(header, CENTRAL_DISK_OFFSET);
            boolean required = size == ZIP64_INT_SENTINEL
                    || compressed == ZIP64_INT_SENTINEL
                    || localHeaderOffset == ZIP64_INT_SENTINEL
                    || disk == ZIP64_SHORT_SENTINEL;
            if (required) {
                if (zip64 == null) throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
                if (size == ZIP64_INT_SENTINEL) size = zip64Long(zip64);
                if (compressed == ZIP64_INT_SENTINEL) compressed = zip64Long(zip64);
                if (localHeaderOffset == ZIP64_INT_SENTINEL) localHeaderOffset = zip64Long(zip64);
                if (disk == ZIP64_SHORT_SENTINEL) {
                    require(zip64.remaining() >= Integer.BYTES, INCONSISTENT_ENTRY);
                    disk = Integer.toUnsignedLong(zip64.getInt());
                }
                require(!zip64.hasRemaining(), INCONSISTENT_ENTRY);
            } else if (zip64 != null && zip64.hasRemaining()) {
                int length = zip64.remaining();
                require(
                        length == ZIP64_SIZES_BYTES
                                || length == ZIP64_SIZES_AND_OFFSET_BYTES
                                || length == ZIP64_ALL_VALUES_BYTES,
                        INCONSISTENT_ENTRY);
                require(zip64.getLong() == size && zip64.getLong() == compressed, INCONSISTENT_ENTRY);
                if (length >= ZIP64_SIZES_AND_OFFSET_BYTES) {
                    require(zip64.getLong() == localHeaderOffset, INCONSISTENT_ENTRY);
                }
                if (length == ZIP64_ALL_VALUES_BYTES) {
                    require(Integer.toUnsignedLong(zip64.getInt()) == disk, INCONSISTENT_ENTRY);
                }
            }
            require(
                    size == entry.getSize()
                            && compressed == entry.getCompressedSize()
                            && localHeaderOffset == entry.getLocalHeaderOffset()
                            && disk == 0,
                    INCONSISTENT_ENTRY);
        }

        void verifyLocalSizes(ByteBuffer header, ZipArchiveEntry entry) {
            boolean described = entry.getGeneralPurposeBit().usesDataDescriptor();
            long size = unsignedInt(header, LOCAL_EXPANDED_SIZE_OFFSET);
            long compressed = unsignedInt(header, LOCAL_COMPRESSED_SIZE_OFFSET);
            if (zip64 != null && zip64.hasRemaining()) {
                require(zip64.remaining() == ZIP64_SIZES_BYTES, INCONSISTENT_ENTRY);
                long zip64Size = zip64.getLong();
                long zip64Compressed = zip64.getLong();
                require(
                        agreesWithEntry(zip64Size, entry.getSize(), described)
                                && agreesWithEntry(zip64Compressed, entry.getCompressedSize(), described),
                        INCONSISTENT_ENTRY);
                require(
                        agreesWithZip64(size, zip64Size, described)
                                && agreesWithZip64(compressed, zip64Compressed, described),
                        INCONSISTENT_ENTRY);
            } else {
                require(
                        size != ZIP64_INT_SENTINEL
                                && compressed != ZIP64_INT_SENTINEL
                                && agreesWithEntry(size, entry.getSize(), described)
                                && agreesWithEntry(compressed, entry.getCompressedSize(), described),
                        INCONSISTENT_ENTRY);
            }
        }

        private static boolean agreesWithZip64(long rawSize, long zip64Size, boolean described) {
            return rawSize == ZIP64_INT_SENTINEL || agreesWithEntry(rawSize, zip64Size, described);
        }

        private static boolean agreesWithEntry(long size, long expected, boolean described) {
            return size == expected || (described && size == 0);
        }

        private static long zip64Long(ByteBuffer field) {
            require(field.remaining() >= Long.BYTES, INCONSISTENT_ENTRY);
            long value = field.getLong();
            require(value >= 0, INCONSISTENT_ENTRY);
            return value;
        }
    }
}
