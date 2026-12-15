package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Rule.CONTENT_TYPE_ENTRIES;
import static org.libprunus.file.FileInspectionRefusalLog.Rule.MALFORMED_XML;
import static org.libprunus.file.FileInspectionRefusalLog.Stage.CONTENT_TYPES;
import static org.libprunus.file.OfficePackageAbort.require;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import javax.xml.stream.XMLStreamReader;
import org.libprunus.core.text.HttpToken;

final class OfficePackageContentTypes {
    static final OfficePackageAbort.Check UNREADABLE_CONTENT_TYPES =
            new OfficePackageAbort.Check(OfficePackageRefusal.XML_UNREADABLE, MALFORMED_XML, CONTENT_TYPES);
    private static final Pattern EXTENSION = Pattern.compile("[A-Za-z0-9_~-]+");
    private final int maximumEntries;
    private final Map<String, String> defaults = new HashMap<>();
    private final Map<String, String> overrides = new HashMap<>();

    private OfficePackageContentTypes(int maximumEntries) {
        this.maximumEntries = maximumEntries;
    }

    static OfficePackageContentTypes withMaximumEntries(int maximumEntries) {
        return new OfficePackageContentTypes(maximumEntries);
    }

    void readElement(XMLStreamReader reader, int depth) {
        require(OfficeOpc.CONTENT_TYPES_NAMESPACE.equals(reader.getNamespaceURI()), UNREADABLE_CONTENT_TYPES);
        if (depth == 1) {
            require("Types".equals(reader.getLocalName()), UNREADABLE_CONTENT_TYPES);
            return;
        }
        require(depth == 2, UNREADABLE_CONTENT_TYPES);
        if (defaults.size() >= maximumEntries - overrides.size()) {
            throw OfficePackageAbort.refused(OfficePackageRefusal.XML_UNREADABLE, CONTENT_TYPE_ENTRIES, CONTENT_TYPES);
        }
        String contentType = OfficePackageXml.attribute(reader, "ContentType", UNREADABLE_CONTENT_TYPES);
        require(isMediaType(contentType), UNREADABLE_CONTENT_TYPES);
        String type = OfficePartName.foldAsciiCase(contentType);
        switch (reader.getLocalName()) {
            case "Override" -> {
                String partName = OfficePackageXml.attribute(reader, "PartName", UNREADABLE_CONTENT_TYPES);
                String partIdentity = OfficePartName.absoluteIdentity(
                        OfficePartName.parseUri(partName, UNREADABLE_CONTENT_TYPES), UNREADABLE_CONTENT_TYPES);
                require(overrides.putIfAbsent(partIdentity, type) == null, UNREADABLE_CONTENT_TYPES);
            }
            case "Default" -> {
                String extension = OfficePackageXml.attribute(reader, "Extension", UNREADABLE_CONTENT_TYPES);
                require(EXTENSION.matcher(extension).matches(), UNREADABLE_CONTENT_TYPES);
                require(
                        defaults.putIfAbsent(OfficePartName.foldAsciiCase(extension), type) == null,
                        UNREADABLE_CONTENT_TYPES);
            }
            default -> throw OfficePackageAbort.refused(UNREADABLE_CONTENT_TYPES);
        }
    }

    private static boolean isMediaType(String contentType) {
        int separator = -1;
        for (int index = 0; index < contentType.length(); index++) {
            char character = contentType.charAt(index);
            if (character == '/') {
                if (index == 0 || separator >= 0) {
                    return false;
                }
                separator = index;
            } else if (!HttpToken.isTokenCharacter(character)) {
                return false;
            }
        }
        return separator >= 0 && separator < contentType.length() - 1;
    }

    String requiredTypeOf(String partIdentity) {
        String type = overrides.get(partIdentity);
        if (type != null) return type;
        int dot = partIdentity.lastIndexOf('.');
        if (dot != -1) {
            String defaultType = defaults.get(partIdentity.substring(dot + 1));
            if (defaultType != null) return defaultType;
        }
        throw OfficePackageAbort.refused(UNREADABLE_CONTENT_TYPES);
    }

    static boolean isXmlPart(String contentType) {
        return isXml(contentType) || "application/vnd.openxmlformats-officedocument.vmldrawing".equals(contentType);
    }

    static boolean isXml(String contentType) {
        return switch (contentType) {
            case "application/xml", "text/xml" -> true;
            default -> contentType.endsWith("+xml");
        };
    }
}
