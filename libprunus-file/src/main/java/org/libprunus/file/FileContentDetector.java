package org.libprunus.file;

import java.io.IOException;
import java.nio.file.Path;

@FunctionalInterface
public interface FileContentDetector {
    FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException;
}
