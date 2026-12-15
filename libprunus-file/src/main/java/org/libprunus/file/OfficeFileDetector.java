package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Stage.PACKAGE;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

public final class OfficeFileDetector implements FileContentDetector {
    private final Kind kind;
    private final OfficePackageRequest.Format format;

    public OfficeFileDetector(Kind kind) {
        this(kind, OfficePackageRequest.Format.STANDARD);
    }

    public OfficeFileDetector(Kind kind, OfficePackageRequest.Format format) {
        this.kind = Objects.requireNonNull(kind);
        this.format = Objects.requireNonNull(format);
    }

    Kind kind() {
        return kind;
    }

    OfficePackageRequest.Format format() {
        return format;
    }

    @Override
    public FileInspectionResult inspect(Path file, FileInspectionBudget budget) throws IOException {
        try {
            OfficePackageChecker.checkFormat(file, kind, format, budget);
            return FileInspectionResult.MATCH;
        } catch (OfficePackageAbort.Refused stopped) {
            return stopped.result().reason().inspectionResult();
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.refuse(PACKAGE).result();
        }
    }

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
        private final String transitionalNamespace;
        private final String strictNamespace;

        Kind(String contentType, String root, String transitionalNamespace, String strictNamespace) {
            this.contentType = contentType;
            this.root = root;
            this.transitionalNamespace = transitionalNamespace;
            this.strictNamespace = strictNamespace;
        }

        @NotApi
        public Optional<String> mainContentType(OfficePackageRequest.Format format) {
            return switch (format) {
                case STANDARD -> Optional.of(contentType);
                case MACRO_ENABLED ->
                    switch (this) {
                        case WORD -> Optional.of("application/vnd.ms-word.document.macroEnabled.main+xml");
                        case SPREADSHEET -> Optional.of("application/vnd.ms-excel.sheet.macroEnabled.main+xml");
                        case PRESENTATION -> Optional.empty();
                    };
            };
        }

        @NotApi
        public String transitionalNamespace() {
            return transitionalNamespace;
        }

        @NotApi
        public boolean isMainNamespace(@Nullable String namespace) {
            return transitionalNamespace.equals(namespace) || strictNamespace.equals(namespace);
        }
    }
}
