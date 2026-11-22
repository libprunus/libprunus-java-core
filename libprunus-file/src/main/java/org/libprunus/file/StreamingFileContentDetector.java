package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;

/** A detector that can validate a stream directly, without reading it from a file first. */
public interface StreamingFileContentDetector extends FileContentDetector {
    FileInspectionResult inspect(InputStream content, FileInspectionBudget budget) throws IOException;
}
