package org.libprunus.file;

import java.net.URI;
import java.util.Set;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class OfficeOpc {
    private static final String PACKAGE_NAMESPACE = "http://schemas.openxmlformats.org/package/2006/";
    static final String CONTENT_TYPES_NAMESPACE = PACKAGE_NAMESPACE + "content-types";
    static final String PACKAGE_RELATIONSHIPS_NAMESPACE = PACKAGE_NAMESPACE + "relationships";
    public static final String OFFICE_RELATIONSHIPS_NAMESPACE =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String STRICT_OFFICE_RELATIONSHIPS_NAMESPACE =
            "http://purl.oclc.org/ooxml/officeDocument/relationships";
    static final String VML_OFFICE_NAMESPACE = "urn:schemas-microsoft-com:office:office";

    private static final String VBA_PROJECT_RELATIONSHIP =
            "http://schemas.microsoft.com/office/2006/relationships/vbaProject";
    private static final String OFFICE_RELATIONSHIP_TYPE = OFFICE_RELATIONSHIPS_NAMESPACE + "/";
    private static final String STRICT_OFFICE_RELATIONSHIP_TYPE = STRICT_OFFICE_RELATIONSHIPS_NAMESPACE + "/";
    private static final Set<String> MAIN_DOCUMENT_RELATIONSHIPS =
            Set.of(OFFICE_RELATIONSHIP_TYPE + "officeDocument", STRICT_OFFICE_RELATIONSHIP_TYPE + "officeDocument");
    private static final Set<String> PROPERTY_RELATIONSHIPS = Set.of(
            PACKAGE_RELATIONSHIPS_NAMESPACE + "/metadata/core-properties",
            "http://schemas.openxmlformats.org/officedocument/2006/relationships/metadata/core-properties",
            OFFICE_RELATIONSHIP_TYPE + "extended-properties",
            STRICT_OFFICE_RELATIONSHIP_TYPE + "extendedProperties",
            OFFICE_RELATIONSHIP_TYPE + "custom-properties",
            STRICT_OFFICE_RELATIONSHIP_TYPE + "customProperties");

    private static final Set<String> WORD_XML_RELATIONSHIPS = Set.of(
            OFFICE_RELATIONSHIP_TYPE + "numbering",
            OFFICE_RELATIONSHIP_TYPE + "settings",
            OFFICE_RELATIONSHIP_TYPE + "styles",
            OFFICE_RELATIONSHIP_TYPE + "header",
            OFFICE_RELATIONSHIP_TYPE + "footer",
            OFFICE_RELATIONSHIP_TYPE + "theme",
            OFFICE_RELATIONSHIP_TYPE + "chart",
            OFFICE_RELATIONSHIP_TYPE + "comments",
            OFFICE_RELATIONSHIP_TYPE + "footnotes",
            OFFICE_RELATIONSHIP_TYPE + "endnotes");

    private static final Set<String> WORKBOOK_XML_RELATIONSHIPS = Set.of(
            "worksheet",
            "chartsheet",
            "styles",
            "sharedStrings",
            "table",
            "theme",
            "comments",
            "drawing",
            "vmlDrawing",
            "externalLink",
            "calcChain",
            "pivotTable",
            "pivotCacheDefinition",
            "pivotCacheRecords",
            "connections",
            "queryTable",
            "chart",
            "metadata");

    private OfficeOpc() {}

    public static boolean isRelationshipType(String type, String role) {
        return type.equals(OFFICE_RELATIONSHIP_TYPE + role) || type.equals(STRICT_OFFICE_RELATIONSHIP_TYPE + role);
    }

    static boolean isVbaProjectRelationship(URI type) {
        return VBA_PROJECT_RELATIONSHIP.equals(type.toString());
    }

    static boolean isMainDocumentRelationship(URI type) {
        return MAIN_DOCUMENT_RELATIONSHIPS.contains(type.toString());
    }

    static boolean readByName(OfficeFileDetector.Kind kind, String main, String part) {
        return switch (part) {
            case "docprops/core.xml", "docprops/app.xml", "docprops/custom.xml" -> true;
            default -> {
                int start = main.lastIndexOf('/') + 1;
                if (kind != OfficeFileDetector.Kind.WORD
                        || start != part.lastIndexOf('/') + 1
                        || !main.regionMatches(0, part, 0, start)) yield false;
                yield switch (part.substring(start)) {
                    case "styles.xml", "settings.xml", "comments.xml" -> true;
                    default -> false;
                };
            }
        };
    }

    static boolean requiresXml(OfficeFileDetector.Kind kind, URI type) {
        String name = type.toString();
        if (isMainDocumentRelationship(type) || PROPERTY_RELATIONSHIPS.contains(name)) return true;
        if (name.startsWith(STRICT_OFFICE_RELATIONSHIP_TYPE)) {
            name = OFFICE_RELATIONSHIP_TYPE + name.substring(STRICT_OFFICE_RELATIONSHIP_TYPE.length());
        }
        return switch (kind) {
            case WORD -> WORD_XML_RELATIONSHIPS.contains(name);
            case SPREADSHEET ->
                name.startsWith(OFFICE_RELATIONSHIP_TYPE)
                        && WORKBOOK_XML_RELATIONSHIPS.contains(name.substring(OFFICE_RELATIONSHIP_TYPE.length()));
            case PRESENTATION -> false;
        };
    }
}
