package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Rule.MALFORMED_XML;
import static org.libprunus.file.FileInspectionRefusalLog.Rule.RELATIONSHIPS_PER_PACKAGE;
import static org.libprunus.file.FileInspectionRefusalLog.Rule.RELATIONSHIPS_PER_SOURCE;
import static org.libprunus.file.FileInspectionRefusalLog.Stage.RELATIONSHIPS;
import static org.libprunus.file.OfficePackageAbort.require;
import static org.libprunus.file.OfficePartName.UNREADABLE_RELATIONSHIPS;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLStreamReader;
import org.jspecify.annotations.Nullable;

final class OfficePackageRelationships {
    private static final OfficePackageAbort.Check NON_XML_TARGET =
            new OfficePackageAbort.Check(OfficePackageRefusal.XML_UNREADABLE, MALFORMED_XML, RELATIONSHIPS);
    private static final URI PACKAGE_ROOT = URI.create("/");
    private final OfficePackageMemberNames members;
    private OfficePackageInspection.SaveMode saveMode = OfficePackageInspection.SaveMode.EDITABLE;
    private OfficePackageInspection.Namespace namespace = OfficePackageInspection.Namespace.TRANSITIONAL;
    private final OfficePackageContentTypes types;
    private final OfficeFileDetector.Kind kind;
    private final OfficePackageExposures exposures;
    private final int maximumRelationshipsPerSource;
    private final int maximumRelationshipsPerPackage;
    private final List<OfficePackageInspection.Relationship> relationships = new ArrayList<>();
    private final Map<String, Set<String>> idsByPart = new HashMap<>();
    private @Nullable String mainDocumentIdentity;
    private boolean vbaProject;

    OfficePackageRelationships(
            OfficePackageMemberNames members,
            OfficePackageContentTypes types,
            OfficeFileDetector.Kind kind,
            OfficePackageExposures exposures,
            FileInspectionBudget budget) {
        this.members = members;
        this.types = types;
        this.kind = kind;
        this.exposures = exposures;
        this.maximumRelationshipsPerSource = budget.maximumOfficeRelationshipsPerSource();
        this.maximumRelationshipsPerPackage = budget.maximumOfficeRelationshipsPerPackage();
    }

    void readRequiredRoot(OfficePackageXml xml, OfficeZipContents contents, OfficeZipMember member) {
        var source = new Source(new OfficePackageInspection.RelationshipOrigin.Root(), PACKAGE_ROOT, new HashSet<>());
        readRelationships(xml, contents, member, source);
    }

    void readPart(OfficePackageXml xml, OfficeZipContents contents, PartRelationships part) {
        var origin = new OfficePackageInspection.RelationshipOrigin.Part(part.sourcePartUri());
        Set<String> ids = new HashSet<>();
        var source = new Source(origin, part.sourcePartUri(), ids);
        readRelationships(xml, contents, part.member(), source);
        if (!ids.isEmpty()) idsByPart.put(part.sourcePartIdentity(), ids);
    }

    private void readRelationships(
            OfficePackageXml xml, OfficeZipContents contents, OfficeZipMember member, Source source) {
        contents.read(
                member,
                input -> xml.read(
                        input,
                        OfficePackageXml.Form.RELATIONSHIPS,
                        (reader, depth) -> readElement(reader, depth, source)));
    }

    void verifySource(String relationshipIdentity) {
        if (OfficePartName.ROOT_RELATIONSHIPS.equals(relationshipIdentity)) return;
        requirePart(OfficePartName.relationshipSource(relationshipIdentity));
    }

    String requiredMainDocumentIdentity() {
        String identity = mainDocumentIdentity;
        if (identity == null) throw OfficePackageAbort.refused(UNREADABLE_RELATIONSHIPS);
        return identity;
    }

    void strictWorkbook() {
        namespace = OfficePackageInspection.Namespace.STRICT;
    }

    OfficePackageInspection.Namespace namespace() {
        return namespace;
    }

    OfficePackageInspection.SaveMode saveMode() {
        return saveMode;
    }

    boolean vbaProject() {
        return vbaProject;
    }

    List<OfficePackageInspection.Relationship> inventory() {
        return List.copyOf(relationships);
    }

    void verifyReferences(XMLStreamReader reader, String sourcePartIdentity) {
        Set<String> ids = null;
        for (int index = 0; index < reader.getAttributeCount(); index++) {
            String attributeNamespace = reader.getAttributeNamespace(index);
            if (OfficeOpc.OFFICE_RELATIONSHIPS_NAMESPACE.equals(attributeNamespace)
                    || OfficeOpc.STRICT_OFFICE_RELATIONSHIPS_NAMESPACE.equals(attributeNamespace)
                    || (OfficeOpc.VML_OFFICE_NAMESPACE.equals(attributeNamespace)
                            && "relid".equals(reader.getAttributeLocalName(index)))) {
                if (ids == null) ids = idsByPart.getOrDefault(sourcePartIdentity, Set.of());
                require(ids.contains(reader.getAttributeValue(index)), UNREADABLE_RELATIONSHIPS);
            }
        }
    }

    private void readElement(XMLStreamReader reader, int depth, Source source) {
        require(OfficeOpc.PACKAGE_RELATIONSHIPS_NAMESPACE.equals(reader.getNamespaceURI()), UNREADABLE_RELATIONSHIPS);
        if (depth == 1) {
            require("Relationships".equals(reader.getLocalName()), UNREADABLE_RELATIONSHIPS);
            return;
        }
        require(depth == 2 && "Relationship".equals(reader.getLocalName()), UNREADABLE_RELATIONSHIPS);
        if (source.ids().size() >= maximumRelationshipsPerSource) {
            throw OfficePackageAbort.refused(
                    OfficePackageRefusal.RELATIONSHIPS_UNREADABLE, RELATIONSHIPS_PER_SOURCE, RELATIONSHIPS);
        }
        if (relationships.size() >= maximumRelationshipsPerPackage) {
            throw OfficePackageAbort.refused(
                    OfficePackageRefusal.RELATIONSHIPS_UNREADABLE, RELATIONSHIPS_PER_PACKAGE, RELATIONSHIPS);
        }
        String id = attribute(reader, "Id");
        require(validId(id) && source.ids().add(id), UNREADABLE_RELATIONSHIPS);
        URI type = OfficePartName.parseUri(attribute(reader, "Type"), UNREADABLE_RELATIONSHIPS);
        require(type.isAbsolute(), UNREADABLE_RELATIONSHIPS);
        String target = attribute(reader, "Target");
        Mode mode = Mode.read(reader.getAttributeValue(XMLConstants.NULL_NS_URI, "TargetMode"));
        boolean mainDocumentRelationship = source.origin() instanceof OfficePackageInspection.RelationshipOrigin.Root
                && OfficeOpc.isMainDocumentRelationship(type);
        OfficePackageInspection.RelationshipTarget resolved = switch (mode) {
            case EXTERNAL -> {
                require(!mainDocumentRelationship, UNREADABLE_RELATIONSHIPS);
                yield new OfficePackageInspection.RelationshipTarget.External(
                        OfficePartName.parseUri(target, UNREADABLE_RELATIONSHIPS));
            }
            case INTERNAL -> internal(source, type, target, mainDocumentRelationship);
        };
        exposures.relationship(type, resolved);
        relationships.add(new OfficePackageInspection.Relationship(source.origin(), id, type, resolved));
    }

    private OfficePackageInspection.RelationshipTarget.Internal internal(
            Source source, URI type, String target, boolean mainDocumentRelationship) {
        if (target.indexOf('%') >= 0) saveMode = OfficePackageInspection.SaveMode.ENCODED_INTERNAL_TARGET;
        var resolved = OfficePartName.resolveTarget(source.resolutionBase(), target);
        String partIdentity = resolved.partIdentity();
        requirePart(partIdentity);
        if (mainDocumentRelationship) {
            require(mainDocumentIdentity == null, UNREADABLE_RELATIONSHIPS);
            mainDocumentIdentity = partIdentity;
        }
        if (OfficeOpc.isVbaProjectRelationship(type)
                && source.origin() instanceof OfficePackageInspection.RelationshipOrigin.Part
                && mainDocumentIdentity != null
                && mainDocumentIdentity.equals(
                        OfficePartName.absoluteIdentity(source.resolutionBase(), UNREADABLE_RELATIONSHIPS))
                && "application/vnd.ms-office.vbaproject".equals(types.requiredTypeOf(partIdentity))) {
            vbaProject = true;
        }
        if (OfficeOpc.requiresXml(kind, type)) {
            require(OfficePackageContentTypes.isXmlPart(types.requiredTypeOf(partIdentity)), NON_XML_TARGET);
        }
        return new OfficePackageInspection.RelationshipTarget.Internal(resolved.partUri());
    }

    private void requirePart(String partIdentity) {
        require(
                !OfficePartName.isRelationships(partIdentity) && members.find(partIdentity) != null,
                UNREADABLE_RELATIONSHIPS);
    }

    private static String attribute(XMLStreamReader reader, String name) {
        return OfficePackageXml.attribute(reader, name, UNREADABLE_RELATIONSHIPS);
    }

    private static boolean validId(String value) {
        int first = value.codePointAt(0);
        if (!nameStart(first)) return false;
        for (int offset = Character.charCount(first); offset < value.length(); ) {
            int point = value.codePointAt(offset);
            if (!nameStart(point)
                    && !(point >= '0' && point <= '9')
                    && point != '-'
                    && point != '.'
                    && point != 0xb7
                    && !(point >= 0x300 && point <= 0x36f)
                    && !(point >= 0x203f && point <= 0x2040)) return false;
            offset += Character.charCount(point);
        }
        return true;
    }

    private static boolean nameStart(int point) {
        return point == '_'
                || (point >= 'A' && point <= 'Z')
                || (point >= 'a' && point <= 'z')
                || (point >= 0xc0 && point <= 0xd6)
                || (point >= 0xd8 && point <= 0xf6)
                || (point >= 0xf8 && point <= 0x2ff)
                || (point >= 0x370 && point <= 0x37d)
                || (point >= 0x37f && point <= 0x1fff)
                || (point >= 0x200c && point <= 0x200d)
                || (point >= 0x2070 && point <= 0x218f)
                || (point >= 0x2c00 && point <= 0x2fef)
                || (point >= 0x3001 && point <= 0xd7ff)
                || (point >= 0xf900 && point <= 0xfdcf)
                || (point >= 0xfdf0 && point <= 0xfffd)
                || (point >= 0x10000 && point <= 0xeffff);
    }

    record PartRelationships(String sourcePartIdentity, URI sourcePartUri, OfficeZipMember member) {}

    private record Source(OfficePackageInspection.RelationshipOrigin origin, URI resolutionBase, Set<String> ids) {}

    private enum Mode {
        INTERNAL,
        EXTERNAL;

        static Mode read(@Nullable String value) {
            if (value == null) return INTERNAL;
            return switch (value) {
                case "Internal" -> INTERNAL;
                case "External" -> EXTERNAL;
                default -> throw OfficePackageAbort.refused(UNREADABLE_RELATIONSHIPS);
            };
        }
    }
}
