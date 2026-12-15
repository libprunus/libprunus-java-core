package org.libprunus.file

import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OpenedInputs

final class OpenedCompoundFile {
    final Path file
    final FileInspectionBudget budget
    final CompoundFileHeader header
    final CompoundFileSectors sectors

    private OpenedCompoundFile(OpenedInputs.OpenedFile file, CompoundFileHeader header, CompoundFileSectors sectors) {
        this.file = file.file
        this.budget = file.budget
        this.header = header
        this.sectors = sectors
    }

    static OpenedCompoundFile open(OpenedInputs opened, Path directory, byte[] bytes,
                                   FileInspectionBudget budget = new FileInspectionBudgetBuilder().build()) {
        def file = opened.open(directory, bytes, budget)
        def header = CompoundFileHeader.read(file.input)
        new OpenedCompoundFile(file, header, new CompoundFileSectors(file.input, budget, header))
    }

    boolean encrypted() {
        CompoundFileDirectory.inspect(sectors, header, budget).encrypted()
    }
}
