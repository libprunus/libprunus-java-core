package org.libprunus.document.text;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.libprunus.file.CompoundFileInspection;
import org.libprunus.file.FileContentDetector;
import org.libprunus.file.FileInspectionBudget;
import org.libprunus.file.FileInspectionResult;

enum LegacyWordDetector implements FileContentDetector {
    INSTANCE;

    private static final int WORD_IDENTIFIER = 0xA5EC;

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        var container = CompoundFileInspection.inspect(file, budget);
        if (container != FileInspectionResult.MATCH) return container;
        long size = Files.size(file);
        if (size > budget.maximumExpandedBytes() || size > Integer.MAX_VALUE) {
            return FileInspectionResult.EXPANDED_TOO_LARGE;
        }
        byte[] bytes;
        try (var source = Files.newInputStream(file)) {
            bytes = source.readNBytes(Math.toIntExact(size));
            if (bytes.length != size || source.read() != -1) throw new IOException("Compound file changed");
        }
        try (var system = new POIFSFileSystem(new ByteArrayInputStream(bytes))) {
            if (!system.getRoot().hasEntryCaseInsensitive("WordDocument")) return FileInspectionResult.MISMATCH;
            try (var document = new HWPFDocument(system)) {
                var base = document.getFileInformationBlock().getFibBase();
                if ((base.getWIdent() & 0xffff) != WORD_IDENTIFIER) return FileInspectionResult.MISMATCH;
                document.getRange().numCharacterRuns();
                return FileInspectionResult.MATCH;
            }
        } catch (EncryptedDocumentException encrypted) {
            return FileInspectionResult.ENCRYPTED;
        } catch (IOException | RuntimeException malformed) {
            // Only the private in-memory container is read during parsing.
            return FileInspectionResult.MISMATCH;
        }
    }
}
