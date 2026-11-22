package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

public final class FileContentInspection {
    private FileContentInspection() {}

    public static FileInspectionResult inspect(FileContentDetector detector, Path file, FileInspectionBudget budget)
            throws IOException {
        try {
            return detector.inspect(file, budget);
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.result();
        }
    }

    public static FileInspectionResult inspect(
            StreamingFileContentDetector detector, InputStream content, FileInspectionBudget budget)
            throws IOException {
        try {
            return detector.inspect(content, budget);
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.result();
        }
    }
}
