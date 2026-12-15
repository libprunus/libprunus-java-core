package org.libprunus.document.word.body;

import java.io.IOException;
import java.io.InputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.PackageRelationshipCollection;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.file.OfficeOpc;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class WordBodyParts {
    private final DocumentBuilder parser;
    private final PackagePart main;

    WordBodyParts(OPCPackage checked) throws InvalidFormatException {
        PackageRelationship relationship = relationship(checked.getRelationships(), "officeDocument");
        if (relationship == null) throw malformed();
        main = checked.getPart(relationship);
        if (main == null) throw malformed();
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            parser = factory.newDocumentBuilder();
            parser.setErrorHandler(new DefaultHandler());
        } catch (ParserConfigurationException unavailable) {
            throw new IllegalStateException("Secure Word XML parser unavailable", unavailable);
        }
    }

    Element body() throws IOException {
        Element document = root(main);
        if (!BodyTraversal.word(document.getNamespaceURI())
                || !document.getLocalName().equals("document")) throw malformed();
        Element body = null;
        for (Node node = document.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element
                    && BodyTraversal.word(element.getNamespaceURI())
                    && element.getLocalName().equals("body")) {
                if (body != null) throw BodyTraversal.unsupported();
                body = element;
            }
        }
        if (body == null) throw BodyTraversal.unsupported();
        return body;
    }

    @Nullable
    Element related(String role) throws IOException, InvalidFormatException {
        PackageRelationship relationship = relationship(main.getRelationships(), role);
        if (relationship == null) return null;
        Element element = root(main.getRelatedPart(relationship));
        if (!BodyTraversal.word(element.getNamespaceURI())
                || !element.getLocalName().equals(role)) throw malformed();
        return element;
    }

    private static @Nullable PackageRelationship relationship(
            PackageRelationshipCollection relationships, String role) {
        PackageRelationship found = null;
        for (var candidate : relationships) {
            String type = candidate.getRelationshipType();
            if (OfficeOpc.isRelationshipType(type, role)) {
                if (found != null || candidate.getTargetMode() != TargetMode.INTERNAL) throw malformed();
                found = candidate;
            }
        }
        return found;
    }

    private Element root(PackagePart part) throws IOException {
        try (InputStream input = part.getInputStream()) {
            return parser.parse(input).getDocumentElement();
        } catch (SAXException invalid) {
            throw malformed();
        }
    }

    private static BodyTraversal.Stopped malformed() {
        return new BodyTraversal.Stopped(new WordBodyReading.Rejected(WordRejection.NOT_A_WORD_DOCUMENT));
    }
}
