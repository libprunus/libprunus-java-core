package org.libprunus.document.opc;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

public final class OfficeContentTypes {
    public static final String MEMBER = "[Content_Types].xml";

    private OfficeContentTypes() {}

    public static XMLInputFactory inputFactory() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        return factory;
    }

    // Keys are "override:<normalized lower-case part>" or "default:<lower-case extension>", values lower-case;
    // a missing member or malformed XML gives empty, while I/O failures propagate.
    public static Optional<Map<String, String>> read(Path packageFile) throws IOException {
        var types = new LinkedHashMap<String, String>();
        try (var zip = new ZipFile(packageFile.toFile())) {
            var entry = zip.getEntry(MEMBER);
            if (entry == null) return Optional.empty();
            try (var input = zip.getInputStream(entry)) {
                var reader = inputFactory().createXMLStreamReader(input);
                while (reader.hasNext()) {
                    if (reader.next() != XMLStreamConstants.START_ELEMENT) continue;
                    String contentType = reader.getAttributeValue(XMLConstants.NULL_NS_URI, "ContentType");
                    if (contentType == null) continue;
                    String type = contentType.toLowerCase(Locale.ROOT);
                    String partName = reader.getAttributeValue(XMLConstants.NULL_NS_URI, "PartName");
                    String extension = reader.getAttributeValue(XMLConstants.NULL_NS_URI, "Extension");
                    if (partName != null) {
                        String part =
                                URI.create(partName).normalize().toString().toLowerCase(Locale.ROOT);
                        types.put("override:" + part, type);
                    } else if (extension != null) {
                        types.put("default:" + extension.toLowerCase(Locale.ROOT), type);
                    }
                }
            } catch (XMLStreamException malformed) {
                return Optional.empty();
            }
        }
        return Optional.of(types);
    }
}
