package org.libprunus.document;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipFile;
import org.libprunus.document.OfficeDocumentEditing.Delta;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Relation;
import org.libprunus.document.opc.OfficeContentTypes;
import org.libprunus.file.OfficeOpc;
import org.libprunus.file.OfficePackageInspection;

final class OfficePreservation {
    private static final Set<String> MACRO_RELATIONSHIP_ROLES =
            Set.of("vbaProject", "vbaProjectSignature", "wordVbaData");
    private static final int READ_BUFFER_BYTES = 8192;

    private OfficePreservation() {}

    static List<Relation> relations(OfficePackageInspection.Checked checked) {
        var relations = new ArrayList<Relation>(checked.relationships().size());
        for (var relationship : checked.relationships()) {
            String owner = switch (relationship.origin()) {
                case OfficePackageInspection.RelationshipOrigin.Root ignored -> "/";
                case OfficePackageInspection.RelationshipOrigin.Part part ->
                    part.part().toString();
            };
            relations.add(
                    switch (relationship.target()) {
                        case OfficePackageInspection.RelationshipTarget.Internal internal ->
                            new Relation(
                                    owner,
                                    relationship.id(),
                                    relationship.type().toString(),
                                    false,
                                    internal.target().toString());
                        case OfficePackageInspection.RelationshipTarget.External external ->
                            new Relation(
                                    owner,
                                    relationship.id(),
                                    relationship.type().toString(),
                                    true,
                                    external.target().toString());
                    });
        }
        return relations;
    }

    static String mainPart(OfficePackageInspection.Checked checked) throws Rejected {
        for (var relationship : checked.relationships()) {
            if (relationship.origin() instanceof OfficePackageInspection.RelationshipOrigin.Root
                    && OfficeOpc.isRelationshipType(relationship.type().toString(), "officeDocument")
                    && relationship.target() instanceof OfficePackageInspection.RelationshipTarget.Internal internal) {
                return internal.target().toString();
            }
        }
        throw new Rejected(Reason.FORMAT);
    }

    static boolean macroFree(OfficePackageInspection.Checked checked) {
        if (checked.vbaProject()) return false;
        for (var relationship : checked.relationships()) {
            String type = relationship.type().toString();
            if (MACRO_RELATIONSHIP_ROLES.contains(type.substring(type.lastIndexOf('/') + 1))) return false;
        }
        return true;
    }

    static boolean predicted(OfficeDocumentEditing original, OfficeDocumentEditing candidate, Delta delta)
            throws IOException {
        BooleanSupplier cancelled = original.limits().cancelled();
        return members(manifest(original, cancelled), manifest(candidate, cancelled), delta)
                && relations(
                        relations(original.revision().checked()),
                        relations(candidate.revision().checked()),
                        delta);
    }

    static boolean retyped(
            OfficeDocumentEditing original, OfficeDocumentEditing converted, String mainPart, String contentType)
            throws IOException {
        BooleanSupplier cancelled = original.limits().cancelled();
        var onlyContentTypes =
                new Delta(List.of(OfficeContentTypes.MEMBER), List.of(), List.of(), List.of(), List.of());
        var expected = contentTypes(original);
        expected.put("override:" + mainPart.toLowerCase(Locale.ROOT), contentType.toLowerCase(Locale.ROOT));
        return members(manifest(original, cancelled), manifest(converted, cancelled), onlyContentTypes)
                && relations(
                        relations(original.revision().checked()),
                        relations(converted.revision().checked()),
                        onlyContentTypes)
                && converted.revision().checked().vbaProject()
                        == original.revision().checked().vbaProject()
                && expected.equals(contentTypes(converted));
    }

    static boolean members(Map<String, String> original, Map<String, String> candidate, Delta delta) {
        Set<String> touched = Set.copyOf(delta.touched());
        Set<String> added = Set.copyOf(delta.added());
        Set<String> removed = Set.copyOf(delta.removed());
        if (!Collections.disjoint(touched, added)
                || !Collections.disjoint(touched, removed)
                || !Collections.disjoint(added, removed)
                || !original.keySet().containsAll(touched)
                || !original.keySet().containsAll(removed)
                || !Collections.disjoint(original.keySet(), added)) {
            return false;
        }
        var expectedNames = new HashSet<>(original.keySet());
        expectedNames.removeAll(removed);
        expectedNames.addAll(added);
        if (!candidate.keySet().equals(expectedNames)) return false;
        for (var item : original.entrySet()) {
            String name = item.getKey();
            if (touched.contains(name) || removed.contains(name)) continue;
            if (!item.getValue().equals(candidate.get(name))) return false;
        }
        return true;
    }

    static boolean relations(List<Relation> original, List<Relation> candidate, Delta delta) {
        Map<Relation, Integer> expected = new HashMap<>();
        for (Relation relation : original) expected.merge(relation, 1, Integer::sum);
        for (Relation relation : delta.removedLinks()) {
            Integer remaining = expected.get(relation);
            if (remaining == null) return false;
            if (remaining == 1) {
                expected.remove(relation);
            } else {
                expected.put(relation, remaining - 1);
            }
        }
        for (Relation relation : delta.insertedLinks()) expected.merge(relation, 1, Integer::sum);
        Map<Relation, Integer> actual = new HashMap<>();
        for (Relation relation : candidate) actual.merge(relation, 1, Integer::sum);
        return expected.equals(actual);
    }

    private static Map<String, String> manifest(OfficeDocumentEditing file, BooleanSupplier cancelled)
            throws IOException {
        if (file.revision().format() == Format.XLS) return file.binaryManifest();
        var members = new LinkedHashMap<String, String>();
        try (var zip = new ZipFile(file.path().toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                var entry = entries.nextElement();
                try (var input = zip.getInputStream(entry)) {
                    members.put(entry.getName(), entry.isDirectory() ? "" : sha256(input, cancelled));
                }
            }
        }
        return members;
    }

    private static String sha256(InputStream input, BooleanSupplier cancelled) throws IOException {
        MessageDigest digest = OfficeOpening.digest();
        byte[] buffer = new byte[READ_BUFFER_BYTES];
        int size;
        while ((size = input.read(buffer)) >= 0) {
            if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
            digest.update(buffer, 0, size);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static Map<String, String> contentTypes(OfficeDocumentEditing file) throws IOException {
        return OfficeContentTypes.read(file.path()).orElseThrow(() -> new Rejected(Reason.SELF_CHECK));
    }
}
