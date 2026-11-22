package org.libprunus.file.fixture

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.FileInspectionBudget
import org.libprunus.file.FileInspectionInput

final class OpenedInputs {
    static final class OpenedFile {
        final Path file
        final FileInspectionInput input
        final FileInspectionBudget budget

        OpenedFile(Path file, FileInspectionInput input, FileInspectionBudget budget) {
            this.file = file
            this.input = input
            this.budget = budget
        }
    }

    private final List<FileInspectionInput> inputs = []

    OpenedFile open(Path directory, byte[] bytes, FileInspectionBudget budget = new FileInspectionBudgetBuilder().build()) {
        Path file = Files.write(directory.resolve("file-${inputs.size()}.bin"), bytes)
        def input = new FileInspectionInput(file, budget)
        inputs << input
        new OpenedFile(file, input, budget)
    }

    void close() {
        Throwable first = null
        inputs.each { input ->
            try {
                input.close()
            } catch (Throwable failure) {
                if (first == null) first = failure else first.addSuppressed(failure)
            }
        }
        if (first != null) throw first
    }
}
