package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;

public interface StreamingFileContentDetector extends FileContentDetector {
    FileInspectionResult inspect(InputStream content, FileInspectionBudget budget) throws IOException;
}
