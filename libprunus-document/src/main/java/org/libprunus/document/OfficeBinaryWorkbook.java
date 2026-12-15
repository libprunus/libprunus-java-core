package org.libprunus.document;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import org.apache.poi.EmptyFileException;
import org.apache.poi.hssf.record.ArrayRecord;
import org.apache.poi.hssf.record.AutoFilterInfoRecord;
import org.apache.poi.hssf.record.BOFRecord;
import org.apache.poi.hssf.record.BlankRecord;
import org.apache.poi.hssf.record.BoolErrRecord;
import org.apache.poi.hssf.record.BoundSheetRecord;
import org.apache.poi.hssf.record.CFHeader12Record;
import org.apache.poi.hssf.record.CFHeaderRecord;
import org.apache.poi.hssf.record.CFRule12Record;
import org.apache.poi.hssf.record.CFRuleRecord;
import org.apache.poi.hssf.record.ContinueRecord;
import org.apache.poi.hssf.record.DBCellRecord;
import org.apache.poi.hssf.record.DVALRecord;
import org.apache.poi.hssf.record.DVRecord;
import org.apache.poi.hssf.record.DimensionsRecord;
import org.apache.poi.hssf.record.DrawingGroupRecord;
import org.apache.poi.hssf.record.DrawingRecord;
import org.apache.poi.hssf.record.DrawingSelectionRecord;
import org.apache.poi.hssf.record.EOFRecord;
import org.apache.poi.hssf.record.ExtSSTRecord;
import org.apache.poi.hssf.record.ExtendedFormatRecord;
import org.apache.poi.hssf.record.ExternalNameRecord;
import org.apache.poi.hssf.record.FilePassRecord;
import org.apache.poi.hssf.record.FontRecord;
import org.apache.poi.hssf.record.FormatRecord;
import org.apache.poi.hssf.record.FormulaRecord;
import org.apache.poi.hssf.record.HyperlinkRecord;
import org.apache.poi.hssf.record.IndexRecord;
import org.apache.poi.hssf.record.LabelRecord;
import org.apache.poi.hssf.record.LabelSSTRecord;
import org.apache.poi.hssf.record.MergeCellsRecord;
import org.apache.poi.hssf.record.MulBlankRecord;
import org.apache.poi.hssf.record.MulRKRecord;
import org.apache.poi.hssf.record.NameRecord;
import org.apache.poi.hssf.record.NoteRecord;
import org.apache.poi.hssf.record.NumberRecord;
import org.apache.poi.hssf.record.ObjRecord;
import org.apache.poi.hssf.record.PaneRecord;
import org.apache.poi.hssf.record.RKRecord;
import org.apache.poi.hssf.record.RecalcIdRecord;
import org.apache.poi.hssf.record.RowRecord;
import org.apache.poi.hssf.record.SSTRecord;
import org.apache.poi.hssf.record.SelectionRecord;
import org.apache.poi.hssf.record.SharedFormulaRecord;
import org.apache.poi.hssf.record.StringRecord;
import org.apache.poi.hssf.record.SupBookRecord;
import org.apache.poi.hssf.record.TableRecord;
import org.apache.poi.hssf.record.TextObjectRecord;
import org.apache.poi.hssf.record.WindowTwoRecord;
import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.DocumentInputStream;
import org.apache.poi.poifs.filesystem.Entry;
import org.apache.poi.poifs.filesystem.NotOLE2FileException;
import org.apache.poi.poifs.filesystem.OfficeXmlFileException;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Refusal;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.file.FileInspectionBudget;
import org.libprunus.file.FileInspectionResult;
import org.libprunus.file.OfficePackageInspection;
import org.libprunus.file.OfficePackageInspection.Exposure;
import org.libprunus.file.OfficePackageRefusal;

final class OfficeBinaryWorkbook {
    private static final String VBA_STORAGE = "_VBA_PROJECT_CUR";
    private static final String EMBEDDED_OBJECT_PREFIX = "MBD";
    private static final int RECORD_HEADER_BYTES = 4;
    private static final int SUPBOOK_NON_EXTERNAL_BYTES = 4;
    private static final int EXTERNAL_NAME_OLE = 0x0008;
    private static final int EXTERNAL_NAME_OLE_LINK = 0x0010;
    private static final Set<String> REGENERATED_STREAMS =
            Set.of("\u0005SummaryInformation", "\u0005DocumentSummaryInformation");

    // Records whose bytes legitimately change when rows, cells, strings or styles are edited, together with
    // the index, offset and count records that follow them. Every other record is protected.
    private static final Set<Integer> MUTABLE_RECORDS = Set.of(
            (int) RowRecord.sid,
            (int) DBCellRecord.sid,
            (int) IndexRecord.sid,
            (int) DimensionsRecord.sid,
            (int) BoundSheetRecord.sid,
            (int) RecalcIdRecord.sid,
            (int) BlankRecord.sid,
            (int) MulBlankRecord.sid,
            (int) NumberRecord.sid,
            (int) LabelRecord.sid,
            (int) BoolErrRecord.sid,
            (int) RKRecord.sid,
            (int) MulRKRecord.sid,
            (int) LabelSSTRecord.sid,
            (int) FormulaRecord.sid,
            (int) StringRecord.sid,
            (int) ArrayRecord.sid,
            (int) SharedFormulaRecord.sid,
            (int) TableRecord.sid,
            (int) NameRecord.sid,
            (int) MergeCellsRecord.sid,
            (int) CFHeaderRecord.sid,
            (int) CFRuleRecord.sid,
            (int) CFHeader12Record.sid,
            (int) CFRule12Record.sid,
            (int) DVALRecord.sid,
            (int) DVRecord.sid,
            (int) HyperlinkRecord.sid,
            (int) NoteRecord.sid,
            (int) ObjRecord.sid,
            (int) TextObjectRecord.sid,
            (int) DrawingRecord.sid,
            (int) DrawingGroupRecord.sid,
            (int) DrawingSelectionRecord.sid,
            (int) SelectionRecord.sid,
            (int) PaneRecord.sid,
            (int) WindowTwoRecord.sid,
            (int) SSTRecord.sid,
            (int) ExtSSTRecord.sid,
            (int) ExtendedFormatRecord.sid,
            (int) FontRecord.sid,
            (int) FormatRecord.sid,
            (int) AutoFilterInfoRecord.sid);

    private OfficeBinaryWorkbook() {}

    record Binary(
            OfficePackageInspection.Checked checked,
            Map<String, String> protectedParts,
            Map<String, String> manifest) {}

    static FileInspectionResult detect(Path file, FileInspectionBudget budget) throws IOException {
        try {
            check(file, budget.maximumExpandedBytes(), () -> false);
            return FileInspectionResult.MATCH;
        } catch (Rejected rejected) {
            Refusal refusal = rejected.refusal();
            Optional<OfficePackageRefusal> detail = refusal.detail();
            if (detail.isEmpty()) return FileInspectionResult.MISMATCH;
            return detail.orElseThrow() == OfficePackageRefusal.EXPANDED_BYTES
                    ? FileInspectionResult.EXPANDED_TOO_LARGE
                    : detail.orElseThrow().inspectionResult();
        }
    }

    static Binary check(Path file, long maximumExpandedBytes, BooleanSupplier cancelled) throws IOException {
        if (Files.size(file) > maximumExpandedBytes) throw refused(OfficePackageRefusal.EXPANDED_BYTES);
        try (var system = new POIFSFileSystem(file.toFile(), true)) {
            DirectoryNode root = system.getRoot();
            if (root.hasEntry("EncryptedPackage")) throw refused(OfficePackageRefusal.ENCRYPTED);
            String name = root.hasEntry("Workbook") ? "Workbook" : "Book";
            if (!root.hasEntry(name)) throw refused(OfficePackageRefusal.FORMAT);
            var manifest = new LinkedHashMap<String, String>();
            var exposures = EnumSet.noneOf(Exposure.class);
            long length;
            try (var stream = root.createDocumentInputStream(name)) {
                length = scan(stream, cancelled, manifest, exposures);
            }
            digestDirectories(root, name, cancelled, manifest, exposures);
            boolean vbaProject = root.hasEntry(VBA_STORAGE) && vbaStorage(root);
            var protectedParts = new LinkedHashMap<String, String>();
            if (vbaProject) protectedParts.put(VBA_STORAGE, storageDigest(manifest));
            var checked = new OfficePackageInspection.Checked(
                    List.of(),
                    length,
                    OfficePackageInspection.SaveMode.EDITABLE,
                    OfficePackageInspection.Namespace.TRANSITIONAL,
                    List.copyOf(exposures),
                    vbaProject);
            return new Binary(checked, protectedParts, manifest);
        } catch (NotOLE2FileException | OfficeXmlFileException | EmptyFileException notBinary) {
            throw refused(OfficePackageRefusal.FORMAT);
        }
    }

    private static boolean vbaStorage(DirectoryNode root) throws IOException {
        Entry storage = root.getEntry(VBA_STORAGE);
        return storage instanceof DirectoryNode directory && directory.hasEntry("VBA");
    }

    private static long scan(
            DocumentInputStream stream,
            BooleanSupplier cancelled,
            Map<String, String> manifest,
            EnumSet<Exposure> exposures)
            throws IOException {
        long length = stream.available();
        int depth = 0;
        boolean ended = false;
        boolean previousProtected = false;
        int substream = -1;
        var folds = new Folds();
        while (stream.available() >= RECORD_HEADER_BYTES) {
            if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            int kind = stream.readUShort();
            int size = stream.readUShort();
            if (kind == 0 && size == 0 && ended) continue;
            if (kind == FilePassRecord.sid) throw refused(OfficePackageRefusal.ENCRYPTED);
            if (kind == BOFRecord.sid) {
                depth++;
                if (depth == 1) substream++;
            }
            if (depth <= 0 || size > stream.available()) throw refused(OfficePackageRefusal.FORMAT);
            if (kind == EOFRecord.sid) depth--;
            byte[] payload = stream.readNBytes(size);
            if (payload.length != size) throw refused(OfficePackageRefusal.FORMAT);
            observeLinks(kind, payload, exposures);
            boolean protectedRecord;
            if (kind == ContinueRecord.sid) {
                protectedRecord = previousProtected;
            } else {
                protectedRecord = !MUTABLE_RECORDS.contains(kind);
                previousProtected = protectedRecord;
            }
            if (protectedRecord) folds.add(substream, kind, payload, kind != ContinueRecord.sid);
            ended = depth == 0;
        }
        if (!ended || stream.available() != 0) throw refused(OfficePackageRefusal.FORMAT);
        folds.publish(manifest);
        return length;
    }

    private static void observeLinks(int kind, byte[] payload, EnumSet<Exposure> exposures) {
        if (kind == SupBookRecord.sid && payload.length > SUPBOOK_NON_EXTERNAL_BYTES) {
            exposures.add(Exposure.EXTERNAL_LINK);
        } else if (kind == ExternalNameRecord.sid && payload.length >= 2) {
            int flags = (payload[0] & 0xff) | ((payload[1] & 0xff) << 8);
            if ((flags & EXTERNAL_NAME_OLE_LINK) != 0) {
                exposures.add(Exposure.EMBEDDED_OLE);
            } else if ((flags & EXTERNAL_NAME_OLE) != 0) {
                exposures.add(Exposure.DDE);
            }
        }
    }

    private static void digestDirectories(
            DirectoryNode root,
            String workbookStream,
            BooleanSupplier cancelled,
            Map<String, String> manifest,
            EnumSet<Exposure> exposures)
            throws IOException {
        record Pending(DirectoryNode directory, String path) {}
        var pending = new ArrayDeque<Pending>();
        pending.push(new Pending(root, ""));
        while (!pending.isEmpty()) {
            Pending current = pending.pop();
            for (Entry entry : current.directory()) {
                if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                boolean top = current.path().isEmpty();
                String name = entry.getName();
                if (top && (name.equals(workbookStream) || REGENERATED_STREAMS.contains(name))) continue;
                if (top && entry.isDirectoryEntry() && name.startsWith(EMBEDDED_OBJECT_PREFIX)) {
                    exposures.add(Exposure.EMBEDDED_OLE);
                }
                String path = current.path() + name;
                if (entry instanceof DirectoryNode directory) {
                    manifest.put(path + "/", "");
                    pending.push(new Pending(directory, path + "/"));
                } else {
                    try (var stream = current.directory().createDocumentInputStream(entry)) {
                        manifest.put(path, sha256(stream, cancelled));
                    }
                }
            }
        }
    }

    private static String storageDigest(Map<String, String> manifest) {
        var folded = digest();
        for (var item : new TreeMap<>(manifest).entrySet()) {
            if (!item.getKey().startsWith(VBA_STORAGE + "/")) continue;
            folded.update(
                    (item.getKey() + '=' + item.getValue() + '\n').getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return java.util.HexFormat.of().formatHex(folded.digest());
    }

    private static String sha256(InputStream input, BooleanSupplier cancelled) throws IOException {
        var folded = digest();
        try (var digesting = new DigestInputStream(input, folded)) {
            byte[] buffer = new byte[8192];
            while (digesting.read(buffer) >= 0) {
                if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            }
        }
        return java.util.HexFormat.of().formatHex(folded.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static Rejected refused(OfficePackageRefusal reason) {
        return OfficeOpening.refused(reason);
    }

    // The protected records of one substream, in stream order, folded into one count and one digest.
    private static final class Folds {
        private final Map<Integer, MessageDigest> digests = new LinkedHashMap<>();
        private final Map<Integer, Integer> counts = new LinkedHashMap<>();

        void add(int substream, int kind, byte[] payload, boolean newRecord) {
            MessageDigest folded = digests.computeIfAbsent(substream, ignored -> digest());
            if (newRecord) counts.merge(substream, 1, Integer::sum);
            folded.update((byte) kind);
            folded.update((byte) (kind >>> 8));
            folded.update((byte) payload.length);
            folded.update((byte) (payload.length >>> 8));
            folded.update(payload);
        }

        void publish(Map<String, String> manifest) {
            manifest.put("Workbook#substreams", Integer.toString(digests.size()));
            for (var item : digests.entrySet()) {
                int substream = item.getKey();
                manifest.put(
                        "Workbook#" + substream,
                        counts.getOrDefault(substream, 0)
                                + ":"
                                + java.util.HexFormat.of()
                                        .formatHex(item.getValue().digest()));
            }
        }
    }
}
