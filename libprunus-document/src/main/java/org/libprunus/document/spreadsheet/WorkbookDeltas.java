package org.libprunus.document.spreadsheet;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipFile;
import org.apache.poi.openxml4j.opc.ContentTypes;
import org.apache.poi.openxml4j.opc.PackageRelationshipTypes;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Delta;
import org.libprunus.document.OfficeDocumentEditing.Limits;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Relation;
import org.libprunus.document.OfficeDocumentEditing.Source;
import org.libprunus.document.opc.OfficeContentTypes;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Touch;
import org.libprunus.file.OfficePackageInspection;

// The part and relationship changes a command may cause, taken from what the serializer would really emit.
final class WorkbookDeltas {
    private static final String WORKSHEETS = "xl/worksheets/";
    private static final String SHEET_RELATIONSHIPS = "xl/worksheets/_rels/";
    private static final List<String> REMOVABLE_RELATIONSHIPS =
            List.of("/worksheet", "/calcChain", "/comments", "/vmlDrawing", "/table", "/drawing");

    private static final String ROOT_OWNER = "/";
    private static final String WORKBOOK_OWNER = "/xl/workbook.xml";
    private static final String XML_EXTENSION = "xml";

    private WorkbookDeltas() {}

    // Parts the serializer adds on its own when a package lacks them, each reachable from exactly one expected owner.
    private enum Generated {
        STYLES(
                XSSFRelation.STYLES.getDefaultFileName().substring(1),
                WORKBOOK_OWNER,
                "xl/_rels/workbook.xml.rels",
                XSSFRelation.STYLES.getRelation(),
                XSSFRelation.STYLES.getContentType()),
        SHARED_STRINGS(
                XSSFRelation.SHARED_STRINGS.getDefaultFileName().substring(1),
                WORKBOOK_OWNER,
                "xl/_rels/workbook.xml.rels",
                XSSFRelation.SHARED_STRINGS.getRelation(),
                XSSFRelation.SHARED_STRINGS.getContentType()),
        CORE_PROPERTIES(
                "docProps/core.xml",
                ROOT_OWNER,
                "_rels/.rels",
                PackageRelationshipTypes.CORE_PROPERTIES,
                ContentTypes.CORE_PROPERTIES_PART);

        private final String member;
        private final String owner;
        private final String ownerRelationships;
        private final String relationshipType;
        private final String contentType;

        Generated(String member, String owner, String ownerRelationships, String relationshipType, String contentType) {
            this.member = member;
            this.owner = owner;
            this.ownerRelationships = ownerRelationships;
            this.relationshipType = relationshipType;
            this.contentType = contentType;
        }

        static @Nullable Generated of(String member) {
            for (Generated generated : values()) if (generated.member.equals(member)) return generated;
            return null;
        }
    }

    static Delta predict(OfficeDocumentEditing file, Workbook book, Applied applied, Limits limits) throws IOException {
        if (file.revision().format() == OfficeDocumentEditing.Format.XLS) {
            return new Delta(List.of(), List.of(), List.of(), List.of(), List.of());
        }
        Path dry = Files.createTempFile("workbook-emission", ".xlsx");
        try {
            try (var output = new BufferedOutputStream(Files.newOutputStream(dry))) {
                book.write(output);
            }
            return compare(file, book, applied, limits, dry);
        } finally {
            Files.deleteIfExists(dry);
        }
    }

    private static Delta compare(OfficeDocumentEditing file, Workbook book, Applied applied, Limits limits, Path dry)
            throws IOException {
        Set<String> original = names(file.path());
        Set<String> emitted = names(dry);
        Set<String> exact = new LinkedHashSet<>();
        List<String> prefixes = new ArrayList<>();
        List<String> existing = new ArrayList<>();
        for (Touch touch : applied.touches()) {
            switch (touch) {
                case WORKBOOK -> {
                    exact.add("xl/workbook.xml");
                    exact.add("xl/_rels/workbook.xml.rels");
                    exact.add("docProps/app.xml");
                }
                case STYLES -> exact.add("xl/styles.xml");
                case STRINGS -> exact.add("xl/sharedStrings.xml");
                case CALC_CHAIN -> exact.add("xl/calcChain.xml");
                case COMMENTS -> {
                    existing.add("xl/comments");
                    existing.add("xl/drawings/vmlDrawing");
                }
                case TABLES -> existing.add("xl/tables/");
                case PROPERTIES -> {
                    exact.add("docProps/core.xml");
                    exact.add("docProps/app.xml");
                    exact.add("docProps/custom.xml");
                }
                case SHEET_ADDED, SHEET_REMOVED -> {
                    prefixes.add(WORKSHEETS);
                    prefixes.add("xl/drawings/");
                    prefixes.add("xl/comments");
                    prefixes.add("xl/tables/");
                }
            }
        }
        prefixes.addAll(existing);
        for (int ordinal : applied.overlaySheets()) {
            if (ordinal >= book.getNumberOfSheets() || !(book.getSheetAt(ordinal) instanceof XSSFSheet sheet)) continue;
            String part = sheet.getPackagePart().getPartName().getName().substring(1);
            exact.add(part);
            exact.add(SHEET_RELATIONSHIPS + part.substring(part.lastIndexOf('/') + 1) + ".rels");
        }
        var added = new TreeSet<String>();
        var removed = new TreeSet<String>();
        for (String name : emitted) if (!original.contains(name)) added.add(name);
        for (String name : original) if (!emitted.contains(name)) removed.add(name);
        var before = relations(file.revision().checked());
        List<Relation> after;
        try (var input = Files.newInputStream(dry);
                var emission = OfficeDocumentEditing.open(
                        new Source(input, file.revision().format(), limits))) {
            after = relations(emission.revision().checked());
        }
        @Nullable Map<String, String> emittedTypes = null;
        for (String name : added) {
            Generated generated = Generated.of(name);
            if (generated == null) {
                if (!allowed(name, exact, prefixes)) throw new Rejected(Reason.SELF_CHECK);
            } else {
                if (emittedTypes == null) {
                    emittedTypes = OfficeContentTypes.read(dry).orElseThrow(() -> new Rejected(Reason.SELF_CHECK));
                }
                if (!bound(generated, after, emittedTypes)) throw new Rejected(Reason.SELF_CHECK);
                if (original.contains(generated.ownerRelationships)) exact.add(generated.ownerRelationships);
            }
        }
        for (String name : removed) if (!allowed(name, exact, prefixes)) throw new Rejected(Reason.SELF_CHECK);
        var touched = new TreeSet<String>();
        for (String name : original) {
            if (emitted.contains(name) && exact.contains(name)) touched.add(name);
        }
        for (String name : original) {
            if (emitted.contains(name) && !exact.contains(name) && prefixed(name, existing)) {
                touched.add(name);
            }
        }
        if ((!added.isEmpty() || !removed.isEmpty()) && original.contains(OfficeContentTypes.MEMBER))
            touched.add(OfficeContentTypes.MEMBER);
        var inserted = new ArrayList<>(after);
        var vanished = new ArrayList<Relation>();
        for (Relation relation : before) {
            if (!inserted.remove(relation)) vanished.add(relation);
        }
        for (Relation relation : vanished) {
            boolean permitted = false;
            for (String suffix : REMOVABLE_RELATIONSHIPS)
                permitted |= relation.type().endsWith(suffix);
            if (!permitted) throw new Rejected(Reason.SELF_CHECK);
        }
        return new Delta(List.copyOf(touched), List.copyOf(added), List.copyOf(removed), inserted, vanished);
    }

    private static boolean bound(Generated generated, List<Relation> links, Map<String, String> types) {
        String target = "/" + generated.member;
        @Nullable Relation only = null;
        for (Relation link : links) {
            if (link.external() || !link.target().equals(target)) continue;
            if (only != null) return false;
            only = link;
        }
        if (only == null
                || !only.owner().equals(generated.owner)
                || !only.type().equals(generated.relationshipType)) {
            return false;
        }
        String declared = types.get("override:" + target.toLowerCase(Locale.ROOT));
        if (declared == null) declared = types.get("default:" + XML_EXTENSION);
        return generated.contentType.toLowerCase(Locale.ROOT).equals(declared);
    }

    private static boolean allowed(String name, Set<String> exact, List<String> prefixes) {
        return exact.contains(name) || prefixed(name, prefixes);
    }

    private static boolean prefixed(String name, List<String> prefixes) {
        for (String prefix : prefixes) if (name.startsWith(prefix)) return true;
        return false;
    }

    private static Set<String> names(Path path) throws IOException {
        try (var zip = new ZipFile(path.toFile())) {
            var names = new LinkedHashSet<String>();
            for (var entry : Collections.list(zip.entries())) {
                if (!entry.isDirectory()) names.add(entry.getName());
            }
            return names;
        }
    }

    private static List<Relation> relations(OfficePackageInspection.Checked checked) {
        var relations = new ArrayList<Relation>(checked.relationships().size());
        for (var relationship : checked.relationships()) {
            String owner = switch (relationship.origin()) {
                case OfficePackageInspection.RelationshipOrigin.Root ignored -> "/";
                case OfficePackageInspection.RelationshipOrigin.Part part ->
                    part.part().toString();
            };
            boolean external = relationship.target() instanceof OfficePackageInspection.RelationshipTarget.External;
            String target = switch (relationship.target()) {
                case OfficePackageInspection.RelationshipTarget.Internal internal ->
                    internal.target().toString();
                case OfficePackageInspection.RelationshipTarget.External link ->
                    link.target().toString();
            };
            relations.add(
                    new Relation(owner, relationship.id(), relationship.type().toString(), external, target));
        }
        return relations;
    }
}
