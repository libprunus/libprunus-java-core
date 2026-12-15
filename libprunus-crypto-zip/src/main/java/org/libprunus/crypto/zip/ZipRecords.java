package org.libprunus.crypto.zip;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

final class ZipRecords implements AutoCloseable {
    static final int METHOD_DEFLATED = 8;
    static final int VERSION_ZIP64 = 45;

    private static final int LOCAL_HEADER_SIGNATURE = 0x04034b50;
    private static final int DATA_DESCRIPTOR_SIGNATURE = 0x08074b50;
    private static final int CENTRAL_HEADER_SIGNATURE = 0x02014b50;
    private static final int ZIP64_END_SIGNATURE = 0x06064b50;
    private static final int ZIP64_LOCATOR_SIGNATURE = 0x07064b50;
    private static final int END_SIGNATURE = 0x06054b50;

    private static final int FLAG_ENCRYPTED = 0x0001;
    private static final int FLAG_DATA_DESCRIPTOR = 0x0008;
    private static final int FLAG_UTF8_NAME = 0x0800;
    private static final int FLAGS = FLAG_ENCRYPTED | FLAG_DATA_DESCRIPTOR | FLAG_UTF8_NAME;

    private static final int NTFS_BYTES = 36;
    private static final int ZIP64_EXTRA_TAG = 0x0001;
    static final int EXTRA_HEADER_BYTES = 4;
    private static final int ZIP64_FIELD_BYTES = Long.BYTES;
    private static final int ZIP64_END_REMAINING_BYTES = 44;

    private static final long MAXIMUM_CLASSIC_VALUE = 0xFFFFFFFEL;
    private static final int MAXIMUM_CLASSIC_COUNT = 0xFFFE;
    private static final int ALL_ONES_COUNT = 0xFFFF;
    private static final int ALL_ONES_VALUE = 0xFFFFFFFF;

    private static final int SCRATCH_BYTES = 64;

    // A local header always announces the 64-bit sizes: the size is unknown while streaming, and the extra's
    // presence is what tells a reader the data descriptor holds 8-byte sizes.
    private static final byte[] LOCAL_ZIP64_EXTRA = ByteBuffer.allocate(EXTRA_HEADER_BYTES + 2 * ZIP64_FIELD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putShort((short) ZIP64_EXTRA_TAG)
            .putShort((short) (2 * ZIP64_FIELD_BYTES))
            .putLong(0L)
            .putLong(0L)
            .array();

    private final OutputStream target;
    private final ByteBuffer scratch = ByteBuffer.allocate(SCRATCH_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private long position;

    ZipRecords(OutputStream target) {
        this.target = target;
    }

    long position() {
        return position;
    }

    void write(byte[] bytes, int offset, int length) throws IOException {
        target.write(bytes, offset, length);
        position += length;
    }

    void writeLocalHeader(EntryEncryption encryption, DosTime dosTime, byte[] name) throws IOException {
        byte[] extraField = encryption.extraField();
        scratch.putInt(LOCAL_HEADER_SIGNATURE)
                .putShort((short) encryption.versionNeeded())
                .putShort((short) FLAGS)
                .putShort((short) encryption.method())
                .putShort((short) dosTime.time())
                .putShort((short) dosTime.date())
                .putInt(0)
                .putInt(0)
                .putInt(0)
                .putShort((short) name.length)
                .putShort((short) (LOCAL_ZIP64_EXTRA.length + extraField.length + NTFS_BYTES));
        flushScratch();
        write(name, 0, name.length);
        write(LOCAL_ZIP64_EXTRA, 0, LOCAL_ZIP64_EXTRA.length);
        write(extraField, 0, extraField.length);
        writeTime(dosTime);
    }

    void writeDataDescriptor(CentralEntry entry) throws IOException {
        scratch.putInt(DATA_DESCRIPTOR_SIGNATURE)
                .putInt((int) entry.crc())
                .putLong(entry.compressedSize())
                .putLong(entry.uncompressedSize());
        flushScratch();
    }

    void writeCentralDirectory(List<CentralEntry> entries) throws IOException {
        long directoryOffset = position;
        for (CentralEntry entry : entries) {
            writeCentralHeader(entry);
        }
        writeEndRecords(entries.size(), directoryOffset);
    }

    @Override
    public void close() throws IOException {
        target.close();
    }

    private void writeCentralHeader(CentralEntry entry) throws IOException {
        boolean originalOverflows = entry.uncompressedSize() > MAXIMUM_CLASSIC_VALUE;
        boolean compressedOverflows = entry.compressedSize() > MAXIMUM_CLASSIC_VALUE;
        boolean offsetOverflows = entry.headerOffset() > MAXIMUM_CLASSIC_VALUE;
        int zip64DataBytes = ZIP64_FIELD_BYTES
                * ((originalOverflows ? 1 : 0) + (compressedOverflows ? 1 : 0) + (offsetOverflows ? 1 : 0));
        int zip64ExtraBytes = zip64DataBytes == 0 ? 0 : EXTRA_HEADER_BYTES + zip64DataBytes;
        byte[] name = entry.name();
        byte[] extraField = entry.extraField();
        scratch.putInt(CENTRAL_HEADER_SIGNATURE)
                .putShort((short) entry.versionNeeded())
                .putShort((short) entry.versionNeeded())
                .putShort((short) FLAGS)
                .putShort((short) entry.method())
                .putShort((short) entry.dosTime().time())
                .putShort((short) entry.dosTime().date())
                .putInt((int) entry.crc())
                .putInt(classic(entry.compressedSize()))
                .putInt(classic(entry.uncompressedSize()))
                .putShort((short) name.length)
                .putShort((short) (zip64ExtraBytes + extraField.length + NTFS_BYTES))
                .putShort((short) 0)
                .putShort((short) 0)
                .putShort((short) 0)
                .putInt(0)
                .putInt(classic(entry.headerOffset()));
        flushScratch();
        write(name, 0, name.length);
        if (zip64DataBytes != 0) {
            scratch.putShort((short) ZIP64_EXTRA_TAG).putShort((short) zip64DataBytes);
            if (originalOverflows) {
                scratch.putLong(entry.uncompressedSize());
            }
            if (compressedOverflows) {
                scratch.putLong(entry.compressedSize());
            }
            if (offsetOverflows) {
                scratch.putLong(entry.headerOffset());
            }
            flushScratch();
        }
        write(extraField, 0, extraField.length);
        writeTime(entry.dosTime());
    }

    private void writeTime(DosTime time) throws IOException {
        scratch.putShort((short) 0x000a)
                .putShort((short) (NTFS_BYTES - EXTRA_HEADER_BYTES))
                .putInt(0)
                .putShort((short) 1)
                .putShort((short) (3 * Long.BYTES))
                .putLong(time.windowsTicks())
                .putLong(Long.MIN_VALUE)
                .putLong(Long.MIN_VALUE);
        flushScratch();
    }

    private void writeEndRecords(int count, long directoryOffset) throws IOException {
        long directorySize = position - directoryOffset;
        boolean needsZip64 = count > MAXIMUM_CLASSIC_COUNT
                || directorySize > MAXIMUM_CLASSIC_VALUE
                || directoryOffset > MAXIMUM_CLASSIC_VALUE;
        if (needsZip64) {
            long zip64EndOffset = position;
            scratch.putInt(ZIP64_END_SIGNATURE)
                    .putLong(ZIP64_END_REMAINING_BYTES)
                    .putShort((short) VERSION_ZIP64)
                    .putShort((short) VERSION_ZIP64)
                    .putInt(0)
                    .putInt(0)
                    .putLong(count)
                    .putLong(count)
                    .putLong(directorySize)
                    .putLong(directoryOffset);
            flushScratch();
            scratch.putInt(ZIP64_LOCATOR_SIGNATURE)
                    .putInt(0)
                    .putLong(zip64EndOffset)
                    .putInt(1);
            flushScratch();
        }
        int classicCount = count > MAXIMUM_CLASSIC_COUNT ? ALL_ONES_COUNT : count;
        scratch.putInt(END_SIGNATURE)
                .putShort((short) 0)
                .putShort((short) 0)
                .putShort((short) classicCount)
                .putShort((short) classicCount)
                .putInt(classic(directorySize))
                .putInt(classic(directoryOffset))
                .putShort((short) 0);
        flushScratch();
    }

    private static int classic(long value) {
        return value > MAXIMUM_CLASSIC_VALUE ? ALL_ONES_VALUE : (int) value;
    }

    private void flushScratch() throws IOException {
        write(scratch.array(), 0, scratch.position());
        scratch.clear();
    }
}
