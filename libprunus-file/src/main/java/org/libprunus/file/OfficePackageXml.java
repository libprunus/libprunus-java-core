package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Rule.*;
import static org.libprunus.file.OfficePackageRefusal.*;

import java.io.InputStream;
import java.util.OptionalLong;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.libprunus.file.FileInspectionRefusalLog.Rule;
import org.libprunus.file.FileInspectionRefusalLog.Stage;

final class OfficePackageXml {
    private static final String XINCLUDE_NAMESPACE = "http://www.w3.org/2001/XInclude";
    private final Runnable checkpoint;
    private final int maximumDepth;
    private final boolean nodesBounded;
    private final XMLInputFactory factory;
    private long remainingNodes;

    OfficePackageXml(Runnable checkpoint, int maximumDepth, OptionalLong maximumNodes) {
        this.checkpoint = checkpoint;
        this.maximumDepth = maximumDepth;
        this.nodesBounded = maximumNodes.isPresent();
        this.remainingNodes = maximumNodes.orElse(0);
        this.factory = newFactory(maximumDepth);
    }

    private static XMLInputFactory newFactory(int maximumDepth) {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        factory.setProperty(XMLInputFactory.IS_COALESCING, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        // Allow the scanner to report the first excess element before the parser's ceiling.
        int parserDepth = maximumDepth == Integer.MAX_VALUE ? maximumDepth : maximumDepth + 1;
        factory.setProperty("jdk.xml.maxElementDepth", parserDepth);
        factory.setXMLReporter((message, errorType, information, location) -> {
            throw new XMLStreamException("XML parser reported a diagnostic");
        });
        return factory;
    }

    void read(InputStream input, Form form, Elements elements) {
        read(input, form, elements, ignored -> {});
    }

    void read(InputStream input, Form form, Elements elements, Texts texts) {
        checkpoint.run();
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(OfficePackageStreams.nonClosing(input));
            try {
                scan(reader, form, elements, texts);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException malformed) {
            for (Throwable cause = malformed;
                    cause != null;
                    cause = cause == malformed ? malformed.getNestedException() : cause.getCause()) {
                if (cause instanceof OfficePackageAbort stopped) throw stopped;
                if (cause instanceof FileInspectionBudget.Exceeded exhausted) throw exhausted;
            }
            throw form.unreadable(MALFORMED_XML);
        }
        checkpoint.run();
    }

    private void scan(XMLStreamReader reader, Form form, Elements elements, Texts texts) throws XMLStreamException {
        int depth = 0;
        TextRun text = TextRun.NONE;
        while (reader.hasNext()) {
            checkpoint.run();
            switch (reader.next()) {
                case XMLStreamConstants.DTD -> throw form.refused(XML_DTD_FORBIDDEN, DTD);
                case XMLStreamConstants.ENTITY_REFERENCE -> throw form.unreadable(ENTITY);
                case XMLStreamConstants.START_ELEMENT -> {
                    if (depth >= maximumDepth) throw form.refused(XML_STRUCTURE, XML_DEPTH);
                    depth++;
                    consume(1L + reader.getAttributeCount(), form);
                    if (XINCLUDE_NAMESPACE.equals(reader.getNamespaceURI())) throw form.unreadable(XINCLUDE);
                    elements.start(reader, depth);
                    text = TextRun.NONE;
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    depth--;
                    text = TextRun.NONE;
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (form != Form.PART && !reader.isWhiteSpace()) throw form.unreadable(MALFORMED_XML);
                    if (text == TextRun.NONE && reader.getTextLength() != 0) {
                        consume(1, form);
                        text = TextRun.ACTIVE;
                        texts.text(reader);
                    }
                }
                default -> text = TextRun.NONE;
            }
        }
    }

    private void consume(long count, Form form) {
        if (!nodesBounded) return;
        if (count > remainingNodes) throw form.refused(XML_STRUCTURE, XML_NODES);
        remainingNodes -= count;
    }

    static String attribute(XMLStreamReader reader, String name, OfficePackageAbort.Check check) {
        String value = reader.getAttributeValue(XMLConstants.NULL_NS_URI, name);
        if (value == null || value.isEmpty()) throw OfficePackageAbort.refused(check);
        return value;
    }

    @FunctionalInterface
    interface Elements {
        void start(XMLStreamReader reader, int depth);
    }

    @FunctionalInterface
    interface Texts {
        void text(XMLStreamReader reader) throws XMLStreamException;
    }

    enum Form {
        PART(XML_UNREADABLE, Stage.PART),
        CONTENT_TYPES(XML_UNREADABLE, Stage.CONTENT_TYPES),
        RELATIONSHIPS(RELATIONSHIPS_UNREADABLE, Stage.RELATIONSHIPS);

        private final OfficePackageRefusal unreadable;
        private final Stage stage;

        Form(OfficePackageRefusal unreadable, Stage stage) {
            this.unreadable = unreadable;
            this.stage = stage;
        }

        OfficePackageAbort.Refused unreadable(Rule rule) {
            return refused(unreadable, rule);
        }

        OfficePackageAbort.Refused refused(OfficePackageRefusal reason, Rule rule) {
            return OfficePackageAbort.refused(reason, rule, stage);
        }
    }

    private enum TextRun {
        NONE,
        ACTIVE
    }
}
