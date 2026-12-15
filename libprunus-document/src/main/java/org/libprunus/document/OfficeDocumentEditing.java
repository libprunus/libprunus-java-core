package org.libprunus.document;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serial;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.io.output.CloseShieldOutputStream;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.file.FileContentDetector;
import org.libprunus.file.FileInspectionLimits;
import org.libprunus.file.OfficeFileDetector;
import org.libprunus.file.OfficePackageInspection;
import org.libprunus.file.OfficePackageRefusal;
import org.libprunus.file.OfficePackageRequest;

public final class OfficeDocumentEditing implements AutoCloseable {
    @NotApi
    public static final LocalDateTime ENTRY_TIME = LocalDateTime.of(1980, 1, 1, 0, 0);

    // A per-stream timestamp avoids changing the process-wide POI package setting.
    @NotApi
    public static void writePackage(Serialization writer, OutputStream target) throws IOException {
        try (var zip = new FixedTimeZip(CloseShieldOutputStream.wrap(target))) {
            writer.write(zip);
        }
    }

    static final class FixedTimeZip extends ZipArchiveOutputStream {
        FixedTimeZip(OutputStream out) {
            super(out);
        }

        @Override
        public void putArchiveEntry(ZipArchiveEntry entry) throws IOException {
            entry.setTimeLocal(ENTRY_TIME);
            super.putArchiveEntry(entry);
        }
    }

    public enum Format {
        DOCX("docx"),
        DOCM("docm"),
        XLS("xls"),
        XLSX("xlsx"),
        XLSM("xlsm");

        public final String wire;

        Format(String wire) {
            this.wire = wire;
        }

        public boolean word() {
            return switch (this) {
                case DOCX, DOCM -> true;
                case XLS, XLSX, XLSM -> false;
            };
        }

        public boolean macroEnabled() {
            return switch (this) {
                case DOCM, XLSM, XLS -> true;
                case DOCX, XLSX -> false;
            };
        }
    }

    public enum Reason {
        INPUT_BYTES,
        PARAGRAPHS,
        PACKAGE,
        CANCELLED,
        READ_ONLY,
        PROTECTED,
        FORMAT,
        STYLE,
        ADDRESS,
        UNSUPPORTED_DEPENDENCY,
        EXTERNAL_FORMULA,
        SELF_CHECK,
        PRECISION,
        UNMAPPED_VALUE,
        FORMULA,
        ENCRYPTED,
        EXPANDED_BYTES,
        RESULT_ITEMS,
        EVENT_READ_ONLY,
        OUTPUT_BYTES
    }

    public record Refusal(Reason reason, Optional<OfficePackageRefusal> detail, List<String> candidates) {
        public Refusal(Reason reason) {
            this(reason, Optional.empty(), List.of());
        }
    }

    public record Limits(long maximumBytes, FileInspectionLimits inspection, BooleanSupplier cancelled) {}

    public record Source(InputStream input, Format format, Limits limits) {}

    public record Anchor(String address, String revision, String expected) {}

    public record Revision(
            String digest, Format format, OfficePackageInspection.Checked checked, Map<String, String> protectedParts) {
        public boolean hasMacros() {
            return checked.vbaProject();
        }
    }

    public record Saved(
            Revision revision,
            List<OfficeSemanticChanges.Change> changes,
            List<String> synchronizedRanges,
            List<String> unsynchronizedRanges) {}

    public enum Access {
        EDITABLE("editable"),
        ENCODED_INTERNAL_TARGET("encoded_internal_target"),
        EVENT_READ_ONLY("event_read_only"),
        HISTORICAL("historical");

        public final String wire;

        Access(String wire) {
            this.wire = wire;
        }
    }

    public record Identity(String slot, String handle) {}

    public record Index(List<Identity> nodes, long nextIdentity) {
        public Index {
            nodes = List.copyOf(nodes);
        }
    }

    public record Position(String handle, String expected) {}

    public record Context(Index index, long revision, OfficeSemanticChanges baseline) {}

    public record Guard(long expectedRevision, List<Position> positions) {
        public Guard {
            positions = List.copyOf(positions);
        }
    }

    public record Info(
            Format format,
            boolean macroCapable,
            boolean hasMacros,
            List<OfficePackageInspection.Exposure> present,
            Access access,
            long expandedBytes) {
        public Info {
            present = List.copyOf(present);
        }
    }

    public record Edit(Saved saved, Index index, List<Position> current) {
        public Edit {
            current = List.copyOf(current);
        }
    }

    public record Conflict(long revision, List<Position> current, List<String> absent) {
        public Conflict {
            current = List.copyOf(current);
            absent = List.copyOf(absent);
        }
    }

    @NotApi
    public record Relation(String owner, String id, String type, boolean external, String target) {}

    @NotApi
    public record Delta(
            List<String> touched,
            List<String> added,
            List<String> removed,
            List<Relation> insertedLinks,
            List<Relation> removedLinks) {
        public Delta {
            touched = List.copyOf(touched);
            added = List.copyOf(added);
            removed = List.copyOf(removed);
            insertedLinks = List.copyOf(insertedLinks);
            removedLinks = List.copyOf(removedLinks);
        }
    }

    @NotApi
    public static final class Rejected extends IOException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Refusal refusal;

        public Rejected(Refusal refusal) {
            super(refusal.reason().name());
            this.refusal = refusal;
        }

        public Rejected(Reason reason) {
            this(new Refusal(reason));
        }

        public Refusal refusal() {
            return refusal;
        }
    }

    @NotApi
    @FunctionalInterface
    public interface Serialization {
        void write(OutputStream output) throws IOException;
    }

    @NotApi
    @FunctionalInterface
    public interface Reopen {
        Map<String, String> snapshot(OfficeDocumentEditing file) throws IOException;
    }

    private final Path path;
    private final Limits limits;
    private final Revision revision;
    private final Map<String, String> binaryManifest;

    OfficeDocumentEditing(Path path, Limits limits, Revision revision, Map<String, String> binaryManifest) {
        this.path = path;
        this.limits = limits;
        this.revision = revision;
        this.binaryManifest = binaryManifest;
    }

    @NotApi
    public Path path() {
        return path;
    }

    @NotApi
    public Revision revision() {
        return revision;
    }

    Limits limits() {
        return limits;
    }

    Map<String, String> binaryManifest() {
        return binaryManifest;
    }

    public Info info() {
        var checked = revision.checked();
        Format format = revision.format();
        boolean macroCapable = format.macroEnabled();
        boolean hasMacros = revision.hasMacros();
        Access access = switch (checked.saveMode()) {
            case EDITABLE -> Access.EDITABLE;
            case ENCODED_INTERNAL_TARGET -> Access.ENCODED_INTERNAL_TARGET;
        };
        return new Info(format, macroCapable, hasMacros, checked.exposures(), access, checked.expandedBytes());
    }

    public static Index initial() {
        return new Index(List.of(), 1);
    }

    // A stale revision alone also returns every surviving handle's actual content.
    @NotApi
    public static Optional<Conflict> conflict(Guard guard, long revision, Map<String, String> contents) {
        boolean stale = guard.expectedRevision() != revision;
        var current = new ArrayList<Position>(guard.positions().size());
        var absent = new ArrayList<String>();
        for (Position position : guard.positions()) {
            String actual = contents.get(position.handle());
            if (actual == null) {
                absent.add(position.handle());
                stale = true;
            } else {
                current.add(new Position(position.handle(), actual));
                if (!actual.equals(position.expected())) stale = true;
            }
        }
        return stale ? Optional.of(new Conflict(revision, current, absent)) : Optional.empty();
    }

    public static FileContentDetector detector(Format format) {
        return switch (format) {
            case DOCX, DOCM, XLSX, XLSM -> packageDetector(format);
            case XLS -> OfficeBinaryWorkbook::detect;
        };
    }

    static OfficeFileDetector packageDetector(Format format) {
        return new OfficeFileDetector(
                format.word() ? OfficeFileDetector.Kind.WORD : OfficeFileDetector.Kind.SPREADSHEET,
                format.macroEnabled()
                        ? OfficePackageRequest.Format.MACRO_ENABLED
                        : OfficePackageRequest.Format.STANDARD);
    }

    @NotApi
    public static OfficeDocumentEditing open(Source source) throws IOException {
        return OfficeOpening.open(source);
    }

    public static Revision saveAs(Source source, Format target, OutputStream output) throws IOException {
        try (var file = open(source)) {
            file.requireEditable(target);
            return OfficeSaving.saveAs(file, target, output);
        }
    }

    @NotApi
    public void requireEditable(Format target) throws Rejected {
        if (revision.checked().saveMode() == OfficePackageInspection.SaveMode.ENCODED_INTERNAL_TARGET) {
            throw new Rejected(Reason.READ_ONLY);
        }
        if (revision.format() != target && !losslessWordChange(target)) throw new Rejected(Reason.FORMAT);
    }

    private boolean losslessWordChange(Format target) {
        if (!revision.format().word() || !target.word()) return false;
        return target.macroEnabled() || OfficePreservation.macroFree(revision.checked());
    }

    @NotApi
    public Revision save(
            Serialization writer, Reopen reader, Map<String, String> expected, Delta delta, OutputStream output)
            throws IOException {
        return OfficeSaving.save(this, writer, reader, expected, delta, output);
    }

    @Override
    public void close() throws IOException {
        Files.deleteIfExists(path);
    }
}
