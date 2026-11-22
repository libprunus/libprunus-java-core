package org.libprunus.file;

import static org.libprunus.file.OfficePackageArchive.*;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

public final class OfficeFileDetector implements FileContentDetector {
    public enum Kind {
        WORD(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml",
                "document",
                "http://schemas.openxmlformats.org/wordprocessingml/2006/main",
                "http://purl.oclc.org/ooxml/wordprocessingml/main"),
        SPREADSHEET(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                "workbook",
                "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
                "http://purl.oclc.org/ooxml/spreadsheetml/main"),
        PRESENTATION(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml",
                "presentation",
                "http://schemas.openxmlformats.org/presentationml/2006/main",
                "http://purl.oclc.org/ooxml/presentationml/main");

        final String contentType;
        final String root;
        final Set<String> namespaces;

        Kind(String contentType, String root, String transitional, String strict) {
            this.contentType = contentType;
            this.root = root;
            this.namespaces = Set.of(transitional, strict);
        }
    }

    private final Kind kind;

    public OfficeFileDetector(Kind kind) {
        this.kind = Objects.requireNonNull(kind);
    }

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try (FileInspectionInput input = new FileInspectionInput(file, budget)) {
            byte[] signature = new byte[4];
            input.readFully(0, signature, 0, signature.length);
            if (CompoundFileSectors.littleEndianInt(signature, 0) != 0x04034b50) {
                return OfficeEncryption.inspect(input, budget);
            }
            budget.enterContainer();
            try {
                return inspectPackage(input, budget);
            } finally {
                budget.leaveContainer();
            }
        } catch (EOFException | ZipException malformed) {
            return FileInspectionResult.MISMATCH;
        }
    }

    private FileInspectionResult inspectPackage(FileInspectionInput input, FileInspectionBudget budget)
            throws IOException {
        OfficePackageMetadata metadata = new OfficePackageMetadata();
        Map<String, Member> members = new HashMap<>();
        byte[] buffer = new byte[4096];
        try (ZipInputStream zip = new ZipInputStream(input.stream(), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                budget.consumeMember();
                budget.consumeWork();
                String name = OfficePackageMetadata.key(entry.getName());
                require(!members.containsKey(name));
                InputStream expanded = budget.expandedStream(zip);
                switch (name) {
                    case "[content_types].xml" -> metadata.contentTypes(expanded, budget);
                    case "_rels/.rels" -> metadata.relationships(expanded, budget);
                    default -> {}
                }
                drain(expanded, buffer);
                members.put(
                        name,
                        new Member(entry.getSize(), entry.getCompressedSize(), entry.getCrc(), entry.getMethod()));
            }
        }
        Map<String, Long> localOffsets = centralDirectory(input, budget, members);
        String mainPart = metadata.mainPart();
        Long main = localOffsets.get(mainPart);
        if (main == null
                || !members.containsKey("[content_types].xml")
                || !members.containsKey("_rels/.rels")
                || !metadata.matches(kind)) return FileInspectionResult.MISMATCH;
        try (ZipInputStream zip = new ZipInputStream(input.stream(main, input.size() - main), StandardCharsets.UTF_8)) {
            Objects.requireNonNull(zip.getNextEntry());
            OfficePackageMetadata.validateMainPart(nonClosing(zip), kind);
            drain(zip, buffer);
            return FileInspectionResult.MATCH;
        }
    }
}
