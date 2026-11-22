package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class FileInspectionBudget {
    static final int MAXIMUM_READ_PASSES = 8;
    private final long maximumExpandedBytes;
    private final int maximumMembers;
    private final int maximumDepth;
    private final FileInspectionLimits limits;
    private long expandedBytesRead;
    private long physicalBytesRead;
    private long maximumPhysicalBytes;
    private long fileSize;
    private FileState fileState = FileState.UNCONFIGURED;
    private long work;
    private long maximumWork;
    private int membersVisited;
    private int depth;

    FileInspectionBudget(long maximumBytes, FileInspectionLimits limits) {
        this.maximumExpandedBytes = maximumBytes;
        this.maximumMembers = limits.maximumMembers();
        this.maximumDepth = limits.maximumDepth();
        this.maximumWork = maximumMembers;
        this.limits = limits;
    }

    public long maximumExpandedBytes() {
        return maximumExpandedBytes;
    }

    public long remainingExpandedBytes() {
        return Math.max(0, maximumExpandedBytes - expandedBytesRead);
    }

    public long remainingPhysicalBytes() {
        return maximumPhysicalBytes - physicalBytesRead;
    }

    int jsonMaximumDepth() {
        return limits.jsonMaximumDepth();
    }

    int jsonMaximumNumberLength() {
        return limits.jsonMaximumNumberLength();
    }

    int jsonMaximumStringLength() {
        return limits.jsonMaximumStringLength();
    }

    int jsonMaximumNameLength() {
        return limits.jsonMaximumNameLength();
    }

    void prepareFile(long size) {
        if (size < 0) throw new IllegalArgumentException("A file size cannot be negative");
        switch (fileState) {
            case UNCONFIGURED -> {
                long physicalBytes;
                long workItems;
                try {
                    physicalBytes = Math.multiplyExact(size, MAXIMUM_READ_PASSES);
                    workItems = Math.addExact(physicalBytes, maximumMembers);
                } catch (ArithmeticException overflow) {
                    throw exceeded();
                }
                maximumPhysicalBytes = physicalBytes;
                maximumWork = workItems;
                fileSize = size;
                fileState = FileState.CONFIGURED;
            }
            case CONFIGURED -> {
                if (fileSize != size) throw new IllegalArgumentException("An inspection budget belongs to one file");
            }
        }
    }

    void consumePhysicalBytes(long count) {
        if (count < 0) throw new IllegalArgumentException("A physical read count cannot be negative");
        if (count > remainingPhysicalBytes()) throw exceeded();
        physicalBytesRead += count;
    }

    public void consumeExpandedBytes(long count) {
        if (count < 0) throw new IllegalArgumentException("An expanded read count cannot be negative");
        if (count > Long.MAX_VALUE - expandedBytesRead) throw expansionExceeded();
        expandedBytesRead += count;
        if (expandedBytesRead > maximumExpandedBytes) throw expansionExceeded();
    }

    InputStream expandedStream(InputStream source) {
        return new InputStream() {
            private final byte[] single = new byte[1];

            @Override
            public int read() throws IOException {
                return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, bytes.length);
                if (length == 0) return 0;
                if (expandedBytesRead > maximumExpandedBytes) throw expansionExceeded();
                int wanted = (int) Math.min(length, Math.max(1, remainingExpandedBytes()));
                int read = source.read(bytes, offset, wanted);
                if (read > 0) consumeExpandedBytes(read);
                return read;
            }

            @Override
            public long skip(long count) throws IOException {
                if (count <= 0) return 0;
                byte[] discard = new byte[4096];
                long skipped = 0;
                while (skipped < count) {
                    int read = read(discard, 0, (int) Math.min(discard.length, count - skipped));
                    if (read < 0) break;
                    skipped += read;
                }
                return skipped;
            }
        };
    }

    public void consumeMember() {
        if (membersVisited >= maximumMembers) throw membersExceeded();
        membersVisited++;
    }

    public void consumeWork() {
        if (work >= maximumWork) throw exceeded();
        work++;
    }

    public void enterContainer() {
        if (depth >= maximumDepth) throw exceeded();
        depth++;
    }

    public void leaveContainer() {
        if (depth == 0) throw new IllegalStateException("No inspected container is open");
        depth--;
    }

    static Exceeded exceeded() {
        return new Exceeded(FileInspectionResult.TOO_COMPLEX);
    }

    static Exceeded expansionExceeded() {
        return new Exceeded(FileInspectionResult.EXPANDED_TOO_LARGE);
    }

    private static Exceeded membersExceeded() {
        return new Exceeded(FileInspectionResult.TOO_MANY_MEMBERS);
    }

    private enum FileState {
        UNCONFIGURED,
        CONFIGURED
    }

    public static final class Exceeded extends RuntimeException {
        private final FileInspectionResult result;

        private Exceeded(FileInspectionResult result) {
            super("File inspection limit exceeded", null, false, false);
            this.result = result;
        }

        public FileInspectionResult result() {
            return result;
        }
    }
}
