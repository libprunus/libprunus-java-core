package org.libprunus.file;

import static org.libprunus.file.LittleEndian.unsignedShort;
import static org.libprunus.file.OfficePackageAbort.INCONSISTENT_ENTRY;
import static org.libprunus.file.OfficePackageAbort.MEMBERS;
import static org.libprunus.file.OfficePackageAbort.require;
import static org.libprunus.file.OfficeZipRecords.CENTRAL_SIGNATURE;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.jspecify.annotations.Nullable;

record OfficeZipDirectory(long start, long end, long members) {
    static final int CENTRAL_RECORD_BYTES = 46;
    static final int CENTRAL_COMPRESSED_SIZE_OFFSET = 20;
    static final int CENTRAL_EXPANDED_SIZE_OFFSET = 24;
    static final int CENTRAL_NAME_LENGTH_OFFSET = 28;
    static final int CENTRAL_EXTRA_LENGTH_OFFSET = 30;
    static final int CENTRAL_COMMENT_LENGTH_OFFSET = 32;
    static final int CENTRAL_DISK_OFFSET = 34;
    static final int CENTRAL_LOCAL_HEADER_OFFSET = 42;

    static OfficeZipEndRecords.Validated validate(FileInspectionInput input, FileInspectionBudget budget)
            throws IOException {
        var validated = OfficeZipEndRecords.find(input, budget);
        budget.consumeMembers((int) validated.directory().members());
        return validated;
    }

    static SpanningStart spanningFrom(long start) {
        return new SpanningStart(start);
    }

    record SpanningStart(long start) {
        SpanningSize size(long size) {
            return new SpanningSize(start, size);
        }
    }

    record SpanningSize(long start, long size) {
        SpanningMembers members(long members) {
            return new SpanningMembers(start, size, members);
        }
    }

    record SpanningMembers(long start, long size, long members) {
        @Nullable
        OfficeZipDirectory endingAt(long end) {
            if (start < 0 || size < 0 || size != end - start) return null;
            return new OfficeZipDirectory(start, end, members);
        }
    }

    boolean validateRecords(FileInspectionInput input, int maximumMembers) throws IOException {
        require(members <= maximumMembers, MEMBERS);
        return walk(input, maximumMembers, RecordReader.PREFLIGHT);
    }

    void readRecords(FileInspectionInput input, RecordReader reader) throws IOException {
        require(walk(input, (int) members, reader), INCONSISTENT_ENTRY);
    }

    private boolean walk(FileInspectionInput input, int maximumMembers, RecordReader reader) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(CENTRAL_RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        long offset = start;
        int count = 0;
        while (offset != end) {
            if (end - offset < CENTRAL_RECORD_BYTES) return false;
            input.readFully(offset, header.array(), 0, CENTRAL_RECORD_BYTES);
            if (header.getInt(0) != CENTRAL_SIGNATURE) return false;
            int length = centralRecordBytes(header);
            if (length > end - offset) return false;
            if (count == maximumMembers) {
                if (reader == RecordReader.PREFLIGHT) throw OfficePackageAbort.refused(MEMBERS);
                return false;
            }
            count++;
            if (reader != RecordReader.PREFLIGHT) reader.read(header, offset);
            offset += length;
        }
        return count == members;
    }

    static int centralRecordBytes(ByteBuffer header) {
        return CENTRAL_RECORD_BYTES
                + unsignedShort(header, CENTRAL_NAME_LENGTH_OFFSET)
                + unsignedShort(header, CENTRAL_EXTRA_LENGTH_OFFSET)
                + unsignedShort(header, CENTRAL_COMMENT_LENGTH_OFFSET);
    }

    @FunctionalInterface
    interface RecordReader {
        RecordReader PREFLIGHT = (header, offset) -> {};

        void read(ByteBuffer header, long offset) throws IOException;
    }
}
