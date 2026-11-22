package org.libprunus.file;

import java.io.EOFException;
import java.io.IOException;

final class OfficeEncryption {
    private OfficeEncryption() {}

    static FileInspectionResult inspect(FileInspectionInput input, FileInspectionBudget budget) throws IOException {
        budget.enterContainer();
        try {
            CompoundFileHeader header = CompoundFileHeader.read(input);
            CompoundFileSectors sectors = new CompoundFileSectors(input, budget, header);
            return CompoundFileDirectory.encrypted(sectors, header, budget)
                    ? FileInspectionResult.ENCRYPTED
                    : FileInspectionResult.MISMATCH;
        } catch (EOFException malformed) {
            return FileInspectionResult.MISMATCH;
        } finally {
            budget.leaveContainer();
        }
    }
}
