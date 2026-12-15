package org.libprunus.file;

import java.io.IOException;

final class OfficeEncryption {
    private OfficeEncryption() {}

    static boolean encrypted(FileInspectionInput input, FileInspectionBudget budget) throws IOException {
        return CompoundFileInspection.inspect(input, budget, CompoundFileInspection.Purpose.ENCRYPTION_PROBE)
                == FileInspectionResult.ENCRYPTED;
    }
}
