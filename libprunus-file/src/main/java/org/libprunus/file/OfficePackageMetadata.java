package org.libprunus.file;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.jspecify.annotations.Nullable;

final class OfficePackageMetadata {
    private static final String TYPES_NAMESPACE = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String RELATIONSHIPS_NAMESPACE =
            "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final Set<String> OFFICE_RELATIONSHIPS = Set.of(
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument",
            "http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument");
    // Kept below the JDK's maximum element depth so a deep main part is refused as too complex instead of failing in
    // the parser as malformed.
    static final int MAXIMUM_ELEMENT_DEPTH = 99;
    private final Map<String, String> overrides = new HashMap<>();
    private final Map<String, String> defaults = new HashMap<>();
    private @Nullable String mainPart;

    void contentTypes(InputStream input, FileInspectionBudget budget) throws IOException {
        XMLStreamReader reader = reader(input);
        int depth = 0;
        try {
            while (reader.hasNext()) {
                int event = next(reader);
                if (event == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                    require(TYPES_NAMESPACE.equals(reader.getNamespaceURI()));
                    if (depth == 1) {
                        require(reader.getLocalName().equals("Types"));
                    } else {
                        require(depth == 2);
                        budget.consumeWork();
                        switch (reader.getLocalName()) {
                            case "Override" -> {
                                String part = target(attribute(reader, "PartName"));
                                require(overrides.putIfAbsent(part, attribute(reader, "ContentType")) == null);
                            }
                            case "Default" ->
                                require(defaults.putIfAbsent(
                                                key(attribute(reader, "Extension")), attribute(reader, "ContentType"))
                                        == null);
                            default -> throw malformed();
                        }
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) depth--;
            }
            require(depth == 0);
        } catch (XMLStreamException invalid) {
            throw xmlFailure(invalid);
        } finally {
            close(reader);
        }
    }

    void relationships(InputStream input, FileInspectionBudget budget) throws IOException {
        XMLStreamReader reader = reader(input);
        Set<String> identifiers = new HashSet<>();
        int depth = 0;
        try {
            while (reader.hasNext()) {
                int event = next(reader);
                if (event == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                    require(RELATIONSHIPS_NAMESPACE.equals(reader.getNamespaceURI()));
                    if (depth == 1) {
                        require(reader.getLocalName().equals("Relationships"));
                    } else {
                        require(depth == 2 && reader.getLocalName().equals("Relationship"));
                        budget.consumeWork();
                        require(identifiers.add(attribute(reader, "Id")));
                        if (OFFICE_RELATIONSHIPS.contains(attribute(reader, "Type"))) {
                            require(mainPart == null);
                            String mode = reader.getAttributeValue(null, "TargetMode");
                            require(mode == null || mode.equals("Internal"));
                            mainPart = target(attribute(reader, "Target"));
                        }
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) depth--;
            }
            require(depth == 0);
        } catch (XMLStreamException invalid) {
            throw xmlFailure(invalid);
        } finally {
            close(reader);
        }
    }

    String mainPart() throws IOException {
        String target = mainPart;
        if (target == null) throw malformed();
        return target;
    }

    boolean matches(OfficeFileDetector.Kind kind) throws IOException {
        String part = mainPart();
        String contentType = overrides.get(part);
        if (contentType == null) {
            int period = part.lastIndexOf('.');
            contentType = period < 0 ? null : defaults.get(part.substring(period + 1));
        }
        return contentType != null && kind.contentType.equals(key(contentType));
    }

    static void validateMainPart(InputStream input, OfficeFileDetector.Kind kind) throws IOException {
        XMLStreamReader reader = reader(input);
        int depth = 0;
        boolean root = false;
        try {
            while (reader.hasNext()) {
                int event = next(reader);
                if (event == XMLStreamConstants.START_ELEMENT) {
                    if (depth == MAXIMUM_ELEMENT_DEPTH) throw FileInspectionBudget.exceeded();
                    if (depth++ == 0) {
                        require(!root
                                && kind.root.equals(reader.getLocalName())
                                && kind.namespaces.contains(reader.getNamespaceURI()));
                        root = true;
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) depth--;
            }
            require(root && depth == 0);
        } catch (XMLStreamException invalid) {
            throw xmlFailure(invalid);
        } finally {
            close(reader);
        }
    }

    private static XMLStreamReader reader(InputStream input) throws IOException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw new XMLStreamException("External XML resources are refused");
        });
        try {
            return factory.createXMLStreamReader(input);
        } catch (XMLStreamException invalid) {
            throw xmlFailure(invalid);
        }
    }

    private static int next(XMLStreamReader reader) throws XMLStreamException, IOException {
        int event = reader.next();
        require(event != XMLStreamConstants.DTD && event != XMLStreamConstants.ENTITY_REFERENCE);
        require(event != XMLStreamConstants.START_ELEMENT
                || !"http://www.w3.org/2001/XInclude".equals(reader.getNamespaceURI()));
        return event;
    }

    private static String attribute(XMLStreamReader reader, String name) throws IOException {
        String value = reader.getAttributeValue(null, name);
        if (value == null || value.isEmpty()) throw malformed();
        return value;
    }

    private static String target(String value) throws IOException {
        try {
            URI target = new URI(value);
            require(!target.isAbsolute()
                    && target.getRawAuthority() == null
                    && target.getRawQuery() == null
                    && target.getRawFragment() == null);
            String path = target.normalize().getPath();
            if (path == null || path.isEmpty() || path.contains("\\")) throw malformed();
            String part = path.startsWith("/") ? path.substring(1) : path;
            require(namedSegmentsOnly(part));
            return key(part);
        } catch (URISyntaxException invalid) {
            throw malformed();
        }
    }

    // The path is decoded after normalize, so an encoded dot segment only appears here.
    private static boolean namedSegmentsOnly(String part) {
        int start = 0;
        for (int index = 0; index <= part.length(); index++) {
            if (index < part.length() && part.charAt(index) != '/') continue;
            int length = index - start;
            if (length == 0 || isDotSegment(part, start, length)) return false;
            start = index + 1;
        }
        return true;
    }

    private static boolean isDotSegment(String part, int start, int length) {
        return part.charAt(start) == '.' && (length == 1 || (length == 2 && part.charAt(start + 1) == '.'));
    }

    static String key(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character >= 'A' && character <= 'Z') {
                char[] normalized = value.toCharArray();
                for (int remaining = index; remaining < normalized.length; remaining++) {
                    char next = normalized[remaining];
                    if (next >= 'A' && next <= 'Z') normalized[remaining] = (char) (next + ('a' - 'A'));
                }
                return new String(normalized);
            }
        }
        return value;
    }

    private static void close(XMLStreamReader reader) throws IOException {
        try {
            reader.close();
        } catch (XMLStreamException ignored) {
            // The enclosing ZIP stream owns and closes the input.
        }
    }

    private static IOException xmlFailure(XMLStreamException failure) {
        Throwable nested = failure.getNestedException();
        if (nested instanceof java.io.CharConversionException
                || nested instanceof java.nio.charset.CharacterCodingException) return malformed();
        if (nested instanceof IOException inputFailure) return inputFailure;
        if (nested instanceof FileInspectionBudget.Exceeded exceeded) throw exceeded;
        return malformed();
    }

    private static void require(boolean condition) throws IOException {
        if (!condition) throw malformed();
    }

    private static IOException malformed() {
        return new java.io.EOFException("Invalid Office package metadata");
    }
}
