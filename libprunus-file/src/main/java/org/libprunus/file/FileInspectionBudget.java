package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.file.FileInspectionRefusalLog.Rule;
import org.libprunus.file.FileInspectionRefusalLog.Stage;

public final class FileInspectionBudget {
    static final int MAXIMUM_READ_PASSES = 8;
    private final long maximumInputBytes;
    private final long maximumExpandedBytes;
    private final int maximumMembers;
    private final int maximumDepth;
    private final FileInspectionLimits limits;
    private long expandedBytesRead;
    private ExpansionState expansionState = ExpansionState.AVAILABLE;
    private long physicalBytesRead;
    private long maximumPhysicalBytes;
    private long fileSize;
    private FileState fileState = FileState.UNCONFIGURED;
    private long work;
    private long maximumWork;
    private int membersVisited;
    private int depth;

    FileInspectionBudget(long maximumBytes, FileInspectionLimits limits) {
        this.maximumInputBytes = maximumBytes;
        this.maximumExpandedBytes = Math.min(maximumBytes, limits.maximumExpandedBytes());
        this.maximumMembers = limits.maximumMembers();
        this.maximumDepth = limits.maximumDepth();
        this.maximumWork = maximumMembers;
        this.limits = limits;
    }

    @NotApi
    public long maximumInputBytes() {
        return maximumInputBytes;
    }

    @NotApi
    public int maximumMembers() {
        return maximumMembers;
    }

    @NotApi
    public int maximumDepth() {
        return maximumDepth;
    }

    @NotApi
    public long maximumExpandedBytes() {
        return maximumExpandedBytes;
    }

    long remainingExpandedBytes() {
        return expansionState == ExpansionState.REFUSED ? 0 : maximumExpandedBytes - expandedBytesRead;
    }

    long remainingPhysicalBytes() {
        return maximumPhysicalBytes - physicalBytesRead;
    }

    int remainingMembers() {
        return maximumMembers - membersVisited;
    }

    int maximumOfficeXmlDepth() {
        return limits.maximumOfficeXmlDepth();
    }

    int maximumOfficeRelationshipsPerSource() {
        return limits.maximumOfficeRelationshipsPerSource();
    }

    int maximumOfficeRelationshipsPerPackage() {
        return limits.maximumOfficeRelationshipsPerPackage();
    }

    int maximumOfficeContentTypeEntries() {
        return limits.maximumOfficeContentTypeEntries();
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
                    throw complexityExceeded();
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
        if (count > remainingPhysicalBytes()) throw complexityExceeded();
        physicalBytesRead += count;
    }

    @NotApi
    public void consumeExpandedBytes(long count) {
        if (count < 0) throw new IllegalArgumentException("An expanded read count cannot be negative");
        if (expansionState == ExpansionState.REFUSED) throw expansionExceeded();
        if (count > maximumExpandedBytes - expandedBytesRead) throw refuseExpansion();
        expandedBytesRead += count;
    }

    InputStream expandedStream(InputStream source) {
        return new InputStream() {
            private final byte[] single = new byte[1];

            @Override
            public int read() throws IOException {
                return read(single, 0, 1) < 0 ? -1 : Byte.toUnsignedInt(single[0]);
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, bytes.length);
                if (length == 0) return 0;
                if (expansionState == ExpansionState.REFUSED) throw expansionExceeded();
                long remaining = maximumExpandedBytes - expandedBytesRead;
                if (remaining == 0) {
                    if (source.read() < 0) return -1;
                    throw refuseExpansion();
                }
                int count = source.read(bytes, offset, (int) Math.min(length, remaining));
                if (count > 0) expandedBytesRead += count;
                return count;
            }
        };
    }

    private Exceeded refuseExpansion() {
        expansionState = ExpansionState.REFUSED;
        return expansionExceeded();
    }

    @NotApi
    public void consumeMember() {
        consumeMembers(1);
    }

    void consumeMembers(int count) {
        if (count > remainingMembers()) throw membersExceeded();
        membersVisited += count;
    }

    void consumeWork() {
        if (work >= maximumWork) throw complexityExceeded();
        work++;
    }

    void requireDepth(int nested) {
        if (nested > maximumDepth - depth) throw complexityExceeded();
    }

    @NotApi
    public void enterContainer() {
        requireDepth(1);
        depth++;
    }

    @NotApi
    public void leaveContainer() {
        if (depth == 0) throw new IllegalStateException("No inspected container is open");
        depth--;
    }

    static Exceeded complexityExceeded() {
        return new Exceeded(Limit.COMPLEXITY);
    }

    static Exceeded expansionExceeded() {
        return new Exceeded(Limit.EXPANDED_BYTES);
    }

    private static Exceeded membersExceeded() {
        return new Exceeded(Limit.MEMBERS);
    }

    private enum FileState {
        UNCONFIGURED,
        CONFIGURED
    }

    private enum ExpansionState {
        AVAILABLE,
        REFUSED
    }

    enum Limit {
        COMPLEXITY(Rule.COMPLEXITY, FileInspectionResult.TOO_COMPLEX, OfficePackageRefusal.TOO_COMPLEX),
        EXPANDED_BYTES(
                Rule.EXPANDED_BYTES, FileInspectionResult.EXPANDED_TOO_LARGE, OfficePackageRefusal.EXPANDED_BYTES),
        MEMBERS(Rule.MEMBERS, FileInspectionResult.TOO_MANY_MEMBERS, OfficePackageRefusal.MEMBERS);

        private final Rule rule;
        private final FileInspectionResult result;
        private final OfficePackageRefusal officeRefusal;

        Limit(Rule rule, FileInspectionResult result, OfficePackageRefusal officeRefusal) {
            this.rule = rule;
            this.result = result;
            this.officeRefusal = officeRefusal;
        }
    }

    @NotApi
    public static final class Exceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final Limit limit;

        private Exceeded(Limit limit) {
            super("File inspection limit exceeded", null, false, false);
            this.limit = limit;
        }

        Limit limit() {
            return limit;
        }

        Exceeded refuse(Stage stage) {
            FileInspectionRefusalLog.log(limit.rule, stage);
            return this;
        }

        OfficePackageInspection.Rejected officeResult() {
            return new OfficePackageInspection.Rejected(limit.officeRefusal);
        }

        @NotApi
        public FileInspectionResult result() {
            return limit.result;
        }
    }
}
