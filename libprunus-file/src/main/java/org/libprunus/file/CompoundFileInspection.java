package org.libprunus.file;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import org.libprunus.core.annotation.NotApi;

public final class CompoundFileInspection {
    private CompoundFileInspection() {}

    enum Purpose {
        ENCRYPTION_PROBE,
        DOCUMENT,
        IMAGE
    }

    @NotApi
    public interface Checkpoint {
        void check() throws IOException;
    }

    public static FileInspectionResult inspect(FileChannel file, FileInspectionBudget budget) throws IOException {
        try (var input = new FileInspectionInput(file, budget)) {
            if (input.size() > budget.maximumInputBytes()) return FileInspectionResult.EXPANDED_TOO_LARGE;
            return inspect(input, budget, Purpose.IMAGE);
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.refuse(FileInspectionRefusalLog.Stage.STREAM).result();
        }
    }

    public static FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try (var input = new FileInspectionInput(file, budget)) {
            if (input.size() > budget.maximumExpandedBytes()) return FileInspectionResult.EXPANDED_TOO_LARGE;
            return inspect(input, budget, Purpose.DOCUMENT);
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.refuse(FileInspectionRefusalLog.Stage.PATH).result();
        }
    }

    static FileInspectionResult inspect(FileInspectionInput input, FileInspectionBudget budget, Purpose purpose)
            throws IOException {
        budget.enterContainer();
        try {
            var header = CompoundFileHeader.read(input);
            var sectors = new CompoundFileSectors(input, budget, header);
            var contents = CompoundFileDirectory.inspect(sectors, header, budget);
            if (contents.encrypted()) return FileInspectionResult.ENCRYPTED;
            return switch (purpose) {
                case ENCRYPTION_PROBE -> FileInspectionResult.MISMATCH;
                case DOCUMENT -> reserveStreams(contents, budget, Long.MAX_VALUE);
                // The image reader interprets each property size as a signed integer.
                case IMAGE -> reserveStreams(contents, budget, Integer.MAX_VALUE);
            };
        } catch (CompoundFileHeader.InvalidStructure malformed) {
            return FileInspectionResult.MISMATCH;
        } finally {
            budget.leaveContainer();
        }
    }

    private static FileInspectionResult reserveStreams(
            CompoundFileDirectory.Contents contents, FileInspectionBudget budget, long maximumStreamBytes) {
        if (contents.largestStreamBytes() > maximumStreamBytes) throw FileInspectionBudget.complexityExceeded();
        budget.requireDepth(contents.nestedDepth());
        budget.consumeExpandedBytes(contents.bytes());
        return FileInspectionResult.MATCH;
    }
}
