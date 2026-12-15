package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Stage.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

public final class FileContentInspection {
    private FileContentInspection() {}

    public sealed interface FileInput {
        record File(FileContentDetector detector, Path path, FileInspectionBudget budget) implements FileInput {}

        record Stream(StreamingFileContentDetector detector, InputStream content, FileInspectionBudget budget)
                implements FileInput {}
    }

    public record FileDetection(FileInspectionResult result) {}

    public static FileDetection detect(FileInput input) throws IOException {
        return switch (input) {
            case FileInput.File file -> new FileDetection(inspect(file.detector(), file.path(), file.budget()));
            case FileInput.Stream stream ->
                new FileDetection(inspect(stream.detector(), stream.content(), stream.budget()));
        };
    }

    public static FileInspectionResult inspect(FileContentDetector detector, Path file, FileInspectionBudget budget)
            throws IOException {
        try {
            return detector.inspect(file, budget);
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.refuse(PATH).result();
        }
    }

    public static FileInspectionResult inspect(
            StreamingFileContentDetector detector, InputStream content, FileInspectionBudget budget)
            throws IOException {
        try {
            return detector.inspect(content, budget);
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.refuse(STREAM).result();
        }
    }

    public static OfficePackageInspection inspectOfficePackage(OfficePackageRequest request) throws IOException {
        return OfficePackageChecker.inspect(request);
    }
}
