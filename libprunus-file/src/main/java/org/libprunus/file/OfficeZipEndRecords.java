package org.libprunus.file;

import static org.libprunus.file.LittleEndian.unsignedInt;
import static org.libprunus.file.LittleEndian.unsignedShort;
import static org.libprunus.file.OfficeZipRecords.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.jspecify.annotations.Nullable;

final class OfficeZipEndRecords {
    private static final int ZIP64_LOCATOR_BYTES = 20;
    private static final int ZIP64_END_BYTES = 56;
    private static final int MAXIMUM_COMMENT_BYTES = 0xffff;
    private static final int SCAN_BYTES = 4096 + END_RECORD_BYTES - 1;

    private static final int END_DISK_OFFSET = 4;
    private static final int END_DIRECTORY_DISK_OFFSET = 6;
    private static final int END_DISK_MEMBERS_OFFSET = 8;
    private static final int END_TOTAL_MEMBERS_OFFSET = 10;
    private static final int END_DIRECTORY_SIZE_OFFSET = 12;
    private static final int END_DIRECTORY_START_OFFSET = 16;
    private static final int END_COMMENT_LENGTH_OFFSET = 20;

    private static final int LOCATOR_DISK_OFFSET = 4;
    private static final int LOCATOR_RECORD_OFFSET = 8;
    private static final int LOCATOR_TOTAL_DISKS_OFFSET = 16;

    private static final int ZIP64_PAYLOAD_LENGTH_OFFSET = 4;
    private static final int ZIP64_FIXED_PREFIX_BYTES = 12;
    private static final int ZIP64_DISK_OFFSET = 16;
    private static final int ZIP64_DIRECTORY_DISK_OFFSET = 20;
    private static final int ZIP64_DISK_MEMBERS_OFFSET = 24;
    private static final int ZIP64_TOTAL_MEMBERS_OFFSET = 32;
    private static final int ZIP64_DIRECTORY_SIZE_OFFSET = 40;
    private static final int ZIP64_DIRECTORY_START_OFFSET = 48;

    private OfficeZipEndRecords() {}

    static Validated find(FileInspectionInput input, FileInspectionBudget budget) throws IOException {
        ByteBuffer tail = ByteBuffer.allocate(SCAN_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer endRecord = ByteBuffer.allocate(END_RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer zip64 = ByteBuffer.allocate(ZIP64_END_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        long scanEnd = input.size();
        long lowest = Math.max(0, scanEnd - END_RECORD_BYTES - MAXIMUM_COMMENT_BYTES);
        long latestEndRecordOffset = -1;
        int maximumMembers = budget.remainingMembers();
        while (true) {
            long scanStart = Math.max(lowest, scanEnd - tail.capacity());
            int length = (int) (scanEnd - scanStart);
            input.readFully(scanStart, tail.array(), 0, length);
            for (int offset = length - END_RECORD_BYTES; offset >= 0; offset--) {
                budget.consumeWork();
                if (tail.getInt(offset) != END_SIGNATURE) continue;
                long endRecordOffset = scanStart + offset;
                if (latestEndRecordOffset == -1) latestEndRecordOffset = endRecordOffset;
                if (input.size() - endRecordOffset - END_RECORD_BYTES
                        != unsignedShort(tail, offset + END_COMMENT_LENGTH_OFFSET)) continue;
                System.arraycopy(tail.array(), offset, endRecord.array(), 0, END_RECORD_BYTES);

                OfficeZipDirectory directory = directory(input, endRecord, zip64, endRecordOffset);
                if (directory == null || !directory.validateRecords(input, maximumMembers)) continue;
                if (endRecordOffset != latestEndRecordOffset
                        && selectsDifferentEntries(input, zip64, latestEndRecordOffset, directory)) {
                    throw OfficePackageAbort.refused(OfficePackageAbort.INCONSISTENT_ENTRY);
                }
                return new Validated(directory, endRecordOffset);
            }
            if (scanStart == lowest) break;
            scanEnd = scanStart + END_RECORD_BYTES - 1;
        }
        throw OfficePackageAbort.refused(OfficePackageAbort.INCONSISTENT_ENTRY);
    }

    private static boolean selectsDifferentEntries(
            FileInspectionInput input, ByteBuffer scratch, long endRecordOffset, OfficeZipDirectory accepted)
            throws IOException {
        long start;
        boolean shiftedOffsets = false;
        if (readLocator(input, scratch, endRecordOffset)) {
            long zip64EndRecordOffset = scratch.getLong(LOCATOR_RECORD_OFFSET);
            if (zip64EndRecordOffset < 0 || zip64EndRecordOffset > input.size() - ZIP64_END_BYTES) return false;
            input.readFully(zip64EndRecordOffset, scratch.array(), 0, ZIP64_END_BYTES);
            if (scratch.getInt(0) != ZIP64_END_SIGNATURE) return false;
            start = scratch.getLong(ZIP64_DIRECTORY_START_OFFSET);
        } else {
            input.readFully(endRecordOffset, scratch.array(), 0, END_RECORD_BYTES);
            long relativeStart = unsignedInt(scratch, END_DIRECTORY_START_OFFSET);
            long length = unsignedInt(scratch, END_DIRECTORY_SIZE_OFFSET);
            start = Math.max(relativeStart, endRecordOffset - length);
            shiftedOffsets = start != relativeStart;
        }
        if (start == accepted.start() && !shiftedOffsets) return false;
        if (start < 0 || start > input.size() - Integer.BYTES) return false;
        input.readFully(start, scratch.array(), 0, Integer.BYTES);
        return scratch.getInt(0) == CENTRAL_SIGNATURE;
    }

    private static @Nullable OfficeZipDirectory directory(
            FileInspectionInput input, ByteBuffer endRecord, ByteBuffer zip64, long endRecordOffset)
            throws IOException {
        if (!readLocator(input, zip64, endRecordOffset)) return plain(endRecord, endRecordOffset);

        long locatorOffset = endRecordOffset - ZIP64_LOCATOR_BYTES;
        if (zip64.getInt(LOCATOR_DISK_OFFSET) != 0 || zip64.getInt(LOCATOR_TOTAL_DISKS_OFFSET) != 1) return null;
        long zip64EndRecordOffset = zip64.getLong(LOCATOR_RECORD_OFFSET);
        if (zip64EndRecordOffset < 0 || zip64EndRecordOffset > locatorOffset - ZIP64_END_BYTES) return null;
        input.readFully(zip64EndRecordOffset, zip64.array(), 0, ZIP64_END_BYTES);
        if (zip64.getInt(0) != ZIP64_END_SIGNATURE
                || zip64.getLong(ZIP64_PAYLOAD_LENGTH_OFFSET)
                        != locatorOffset - zip64EndRecordOffset - ZIP64_FIXED_PREFIX_BYTES
                || zip64.getInt(ZIP64_DISK_OFFSET) != 0
                || zip64.getInt(ZIP64_DIRECTORY_DISK_OFFSET) != 0) return null;

        long members = zip64.getLong(ZIP64_TOTAL_MEMBERS_OFFSET);
        if (members != zip64.getLong(ZIP64_DISK_MEMBERS_OFFSET)) return null;
        long start = zip64.getLong(ZIP64_DIRECTORY_START_OFFSET);
        long size = zip64.getLong(ZIP64_DIRECTORY_SIZE_OFFSET);
        var directory = OfficeZipDirectory.spanningFrom(start)
                .size(size)
                .members(members)
                .endingAt(zip64EndRecordOffset);
        return directory != null && agrees(endRecord, directory) ? directory : null;
    }

    private static @Nullable OfficeZipDirectory plain(ByteBuffer endRecord, long endRecordOffset) {
        int members = unsignedShort(endRecord, END_TOTAL_MEMBERS_OFFSET);
        if (unsignedShort(endRecord, END_DISK_OFFSET) != 0
                || unsignedShort(endRecord, END_DIRECTORY_DISK_OFFSET) != 0
                || unsignedShort(endRecord, END_DISK_MEMBERS_OFFSET) != members) return null;
        long start = unsignedInt(endRecord, END_DIRECTORY_START_OFFSET);
        long size = unsignedInt(endRecord, END_DIRECTORY_SIZE_OFFSET);
        return OfficeZipDirectory.spanningFrom(start)
                .size(size)
                .members(members)
                .endingAt(endRecordOffset);
    }

    private static boolean readLocator(FileInspectionInput input, ByteBuffer scratch, long endRecordOffset)
            throws IOException {
        if (endRecordOffset < ZIP64_LOCATOR_BYTES) return false;
        input.readFully(endRecordOffset - ZIP64_LOCATOR_BYTES, scratch.array(), 0, ZIP64_LOCATOR_BYTES);
        return scratch.getInt(0) == ZIP64_LOCATOR_SIGNATURE;
    }

    private static boolean agrees(ByteBuffer endRecord, OfficeZipDirectory directory) {
        int disk = unsignedShort(endRecord, END_DISK_OFFSET);
        int directoryDisk = unsignedShort(endRecord, END_DIRECTORY_DISK_OFFSET);
        int diskMembers = unsignedShort(endRecord, END_DISK_MEMBERS_OFFSET);
        int totalMembers = unsignedShort(endRecord, END_TOTAL_MEMBERS_OFFSET);
        long size = unsignedInt(endRecord, END_DIRECTORY_SIZE_OFFSET);
        long start = unsignedInt(endRecord, END_DIRECTORY_START_OFFSET);
        return (disk == 0 || disk == ZIP64_SHORT_SENTINEL)
                && (directoryDisk == 0 || directoryDisk == ZIP64_SHORT_SENTINEL)
                && (diskMembers == ZIP64_SHORT_SENTINEL || diskMembers == directory.members())
                && (totalMembers == ZIP64_SHORT_SENTINEL || totalMembers == directory.members())
                && (size == ZIP64_INT_SENTINEL || size == directory.end() - directory.start())
                && (start == ZIP64_INT_SENTINEL || start == directory.start());
    }

    record Validated(OfficeZipDirectory directory, long endRecordOffset) {}
}
