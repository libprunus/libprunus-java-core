package org.libprunus.document.word;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.xml.XMLConstants;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.word.WordParts.Part;
import org.libprunus.document.word.WordParts.Role;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

// Settings and document properties: what they say now, and the narrow writes the editor allows.
final class WordProperties {
    private static final String DUBLIN_CORE = "http://purl.org/dc/elements/1.1/";
    private static final String TERMS = "http://purl.org/dc/terms/";
    private static final String CORE = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties";
    private static final String EXTENDED = "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties";
    private static final String CUSTOM = "http://schemas.openxmlformats.org/officeDocument/2006/custom-properties";
    private static final String VARIANT = "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes";
    private static final String INSTANCE = "http://www.w3.org/2001/XMLSchema-instance";
    private static final String CUSTOM_FORMAT = "{D5CDD505-2E9C-101B-9397-08002B2CF9AE}";
    private static final String CORE_NAME = "docProps/core.xml";
    private static final String EXTENDED_NAME = "docProps/app.xml";
    private static final String CUSTOM_NAME = "docProps/custom.xml";
    private static final String PACKAGE_TYPE = "http://schemas.openxmlformats.org/package/2006/relationships/";
    private static final String OFFICE_TYPE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private static final String OFFICE_CONTENT = "application/vnd.openxmlformats-officedocument.";
    private static final List<String> SETTINGS_ORDER = List.of(
            "writeProtection",
            "view",
            "zoom",
            "removePersonalInformation",
            "removeDateAndTime",
            "doNotDisplayPageBoundaries",
            "displayBackgroundShape",
            "printPostScriptOverText",
            "printFractionalCharacterWidth",
            "printFormsData",
            "embedTrueTypeFonts",
            "embedSystemFonts",
            "saveSubsetFonts",
            "saveFormsData",
            "mirrorMargins",
            "alignBordersAndEdges",
            "bordersDoNotSurroundHeader",
            "bordersDoNotSurroundFooter",
            "gutterAtTop",
            "hideSpellingErrors",
            "hideGrammaticalErrors",
            "activeWritingStyle",
            "proofState",
            "formsDesign",
            "attachedTemplate",
            "linkStyles",
            "stylePaneFormatFilter",
            "stylePaneSortMethod",
            "documentType",
            "mailMerge",
            "revisionView",
            "trackRevisions",
            "doNotTrackMoves",
            "doNotTrackFormatting",
            "documentProtection",
            "autoFormatOverride",
            "styleLockTheme",
            "styleLockQFSet",
            "defaultTabStop");

    enum Namespace {
        DUBLIN("dc", DUBLIN_CORE),
        TERM("dcterms", TERMS),
        PACKAGE("cp", CORE);

        private final String prefix;
        private final String uri;

        Namespace(String prefix, String uri) {
            this.prefix = prefix;
            this.uri = uri;
        }
    }

    record Protection(String mode, boolean enforced) {}

    private WordProperties() {}

    private static @Nullable Element root(WordParts parts, Role role) {
        Optional<Part> part = parts.first(role);
        Document document = part.isPresent() ? parts.document(part.get().name()) : null;
        return document == null ? null : document.getDocumentElement();
    }

    static boolean tracking(WordParts parts) {
        Element settings = root(parts, Role.SETTINGS);
        return settings != null && parts.xml().toggle(parts.xml().child(settings, "trackRevisions"));
    }

    static Protection protection(WordParts parts) {
        Element settings = root(parts, Role.SETTINGS);
        Element protection = settings == null ? null : parts.xml().child(settings, "documentProtection");
        if (protection == null) return new Protection("none", false);
        WordXml xml = parts.xml();
        String mode = xml.attribute(protection, "edit");
        boolean enforced = xml.hasAttribute(protection, "enforcement")
                && WordXml.booleanValue(xml.attribute(protection, "enforcement"));
        return new Protection(mode.isEmpty() ? "none" : mode, enforced);
    }

    static Map<String, String> settings(WordParts parts) {
        WordXml xml = parts.xml();
        var values = new LinkedHashMap<String, String>();
        Element settings = root(parts, Role.SETTINGS);
        Protection protection = protection(parts);
        values.put("tracking", onOff(tracking(parts)));
        values.put("protection", protection.mode());
        values.put("enforced", onOff(protection.enforced()));
        values.put(
                "evenAndOddHeaders", onOff(settings != null && xml.toggle(xml.child(settings, "evenAndOddHeaders"))));
        values.put("updateFields", onOff(settings != null && xml.toggle(xml.child(settings, "updateFields"))));
        values.put("defaultTabStop", settings == null ? "" : xml.value(xml.child(settings, "defaultTabStop")));
        String compatibility = "";
        Element compat = settings == null ? null : xml.child(settings, "compat");
        if (compat != null) {
            for (Element setting : xml.children(compat, "compatSetting")) {
                if (xml.attribute(setting, "name").equals("compatibilityMode")) {
                    compatibility = xml.attribute(setting, "val");
                }
            }
        }
        values.put("compatibilityMode", compatibility);
        return values;
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private enum MetadataGroup {
        CORE("core"),
        EXTENDED("extended"),
        CUSTOM("custom");

        private static final Map<String, MetadataGroup> BY_SPELLING = Arrays.stream(values())
                .collect(Collectors.toUnmodifiableMap(group -> group.spelling, Function.identity()));

        private final String spelling;

        MetadataGroup(String spelling) {
            this.spelling = spelling;
        }

        static MetadataGroup parse(String spelling) throws Rejected {
            var group = BY_SPELLING.get(spelling);
            if (group == null) throw new Rejected(Reason.ADDRESS);
            return group;
        }

        String key(String name) {
            return spelling + ":" + name;
        }
    }

    static Map<String, String> metadata(WordParts parts) {
        var values = new LinkedHashMap<String, String>();
        Element core = root(parts, Role.CORE);
        if (core != null) {
            for (Element field : WordXml.elements(core)) {
                values.put(MetadataGroup.CORE.key(field.getLocalName()), field.getTextContent());
            }
        }
        Element extended = root(parts, Role.EXTENDED);
        if (extended != null) {
            for (Element field : WordXml.elements(extended)) {
                values.put(MetadataGroup.EXTENDED.key(field.getLocalName()), field.getTextContent());
            }
        }
        Element custom = root(parts, Role.CUSTOM);
        if (custom != null) {
            for (Element field : WordXml.elements(custom)) {
                if (!"property".equals(field.getLocalName())) continue;
                values.put(MetadataGroup.CUSTOM.key(field.getAttribute("name")), field.getTextContent());
            }
        }
        return values;
    }

    // The schema fixes where a setting may stand among its siblings.
    static void setTracking(WordParts parts, boolean enabled) throws IOException {
        WordXml xml = parts.xml();
        String namespace = xml.namespace();
        Element settings = parts.ensure(
                Role.SETTINGS,
                parts.directory() + "settings.xml",
                namespace,
                "w:settings",
                OFFICE_CONTENT + "wordprocessingml.settings+xml",
                OFFICE_TYPE + "settings");
        for (Element previous : xml.children(settings, "trackRevisions")) settings.removeChild(previous);
        if (enabled) {
            Element created = xml.create(settings, "trackRevisions");
            settings.insertBefore(created, settingsSuccessor(xml, settings, "trackRevisions"));
        }
    }

    @Nullable
    private static Node settingsSuccessor(WordXml xml, Element settings, String name) {
        int own = SETTINGS_ORDER.indexOf(name);
        for (Node node = settings.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element child)) continue;
            int position = SETTINGS_ORDER.indexOf(xml.name(child));
            if (position < 0 || position > own) return child;
        }
        return null;
    }

    static void updateMetadata(WordParts parts, Map<String, String> fields) throws IOException {
        for (var field : fields.entrySet()) {
            String key = field.getKey();
            int separator = key.indexOf(':');
            var group = separator < 0 ? MetadataGroup.CORE : MetadataGroup.parse(key.substring(0, separator));
            String name = separator < 0 ? key : key.substring(separator + 1);
            switch (group) {
                case CORE -> core(parts, name, field.getValue());
                case EXTENDED -> extended(parts, name, field.getValue());
                case CUSTOM -> custom(parts, name, field.getValue());
            }
        }
    }

    private static Namespace coreNamespace(String name) throws Rejected {
        return switch (name) {
            case "title", "subject", "creator", "description", "language", "identifier" -> Namespace.DUBLIN;
            case "created", "modified" -> Namespace.TERM;
            case "keywords", "lastModifiedBy", "revision", "category", "contentStatus", "version", "lastPrinted" ->
                Namespace.PACKAGE;
            default -> throw new Rejected(Reason.ADDRESS);
        };
    }

    private static void core(WordParts parts, String name, String value) throws IOException {
        Namespace namespace = coreNamespace(name);
        Element root = parts.ensure(
                Role.CORE,
                CORE_NAME,
                CORE,
                "cp:coreProperties",
                "application/vnd.openxmlformats-package.core-properties+xml",
                PACKAGE_TYPE + "metadata/core-properties");
        for (Namespace declared : Namespace.values()) {
            if (root.lookupPrefix(declared.uri) == null) {
                root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:" + declared.prefix, declared.uri);
            }
        }
        Element field = null;
        for (Element candidate : WordXml.elements(root)) {
            if (namespace.uri.equals(candidate.getNamespaceURI()) && name.equals(candidate.getLocalName())) {
                field = candidate;
            }
        }
        if (field == null) {
            field = root.getOwnerDocument().createElementNS(namespace.uri, namespace.prefix + ":" + name);
            if (namespace == Namespace.TERM) {
                field.setAttributeNS(INSTANCE, "xsi:type", "dcterms:W3CDTF");
                root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xsi", INSTANCE);
            }
            root.appendChild(field);
        }
        field.setTextContent(value);
    }

    private static void extended(WordParts parts, String name, String value) throws IOException {
        Element root = parts.ensure(
                Role.EXTENDED,
                EXTENDED_NAME,
                EXTENDED,
                "Properties",
                OFFICE_CONTENT + "extended-properties+xml",
                OFFICE_TYPE + "extended-properties");
        for (Element candidate : WordXml.elements(root)) {
            if (name.equals(candidate.getLocalName())) {
                candidate.setTextContent(value);
                return;
            }
        }
        Element field = root.getOwnerDocument().createElementNS(EXTENDED, name);
        field.setTextContent(value);
        root.appendChild(field);
    }

    private static void custom(WordParts parts, String name, String value) throws IOException {
        Element root = parts.ensure(
                Role.CUSTOM,
                CUSTOM_NAME,
                CUSTOM,
                "Properties",
                OFFICE_CONTENT + "custom-properties+xml",
                OFFICE_TYPE + "custom-properties");
        int highest = 1;
        for (Element candidate : WordXml.elements(root)) {
            if (!"property".equals(candidate.getLocalName())) continue;
            if (name.equals(candidate.getAttribute("name"))) {
                Element existing = WordXml.elements(candidate).isEmpty()
                        ? null
                        : WordXml.elements(candidate).getFirst();
                if (existing == null) throw new Rejected(Reason.FORMAT);
                existing.setTextContent(value);
                return;
            }
            highest = Math.max(highest, parseIdentifier(candidate.getAttribute("pid")));
        }
        Element property = root.getOwnerDocument().createElementNS(CUSTOM, "property");
        property.setAttribute("fmtid", CUSTOM_FORMAT);
        property.setAttribute("pid", Integer.toString(highest + 1));
        property.setAttribute("name", name);
        Element content = root.getOwnerDocument().createElementNS(VARIANT, "vt:lpwstr");
        content.setTextContent(value);
        property.appendChild(content);
        root.appendChild(property);
    }

    private static int parseIdentifier(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException malformed) {
            return 0;
        }
    }
}
