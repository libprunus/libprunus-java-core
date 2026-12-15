package org.libprunus.document.word;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Delta;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeDocumentEditing.Relation;
import org.libprunus.document.OfficeDocumentEditing.Revision;
import org.libprunus.file.OfficePackageInspection;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class WordParts implements AutoCloseable {
    enum Role {
        MAIN,
        STYLES,
        NUMBERING,
        SETTINGS,
        COMMENTS,
        FOOTNOTES,
        ENDNOTES,
        HEADER,
        FOOTER,
        CORE,
        EXTENDED,
        CUSTOM
    }

    record Part(String name, Role role, String relationshipId) {}

    static final String TYPES = "[Content_Types].xml";
    static final String ROOT_RELATIONSHIPS = "_rels/.rels";
    private static final String RELATIONSHIPS_NAMESPACE =
            "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String TYPES_NAMESPACE = "http://schemas.openxmlformats.org/package/2006/content-types";

    private final ZipFile zip;
    private final boolean owner;
    private final Revision revision;
    private final String mainName;
    private final String directory;
    private final WordXml xml;
    private final DocumentBuilder parser;
    private final Map<String, Document> documents = new LinkedHashMap<>();
    private final List<Part> parts = new ArrayList<>();
    private final Map<String, String> targets = new LinkedHashMap<>();
    private final LinkedHashSet<String> modified = new LinkedHashSet<>();
    private final LinkedHashSet<String> added = new LinkedHashSet<>();
    private final List<Relation> insertedLinks = new ArrayList<>();
    private final WordStyles styles;
    private final WordNumbering numbering;

    WordParts(OfficeDocumentEditing file) throws IOException {
        revision = file.revision();
        mainName = mainName(revision.checked());
        directory = mainName.substring(0, mainName.lastIndexOf('/') + 1);
        owner = true;
        zip = new ZipFile(file.path().toFile());
        try {
            parser = newParser();
            collect(revision.checked());
            for (Part part : parts) documents.put(part.name(), parse(part.name()));
            Document main = documents.get(mainName);
            if (main == null) throw new Rejected(Reason.FORMAT);
            String namespace = main.getDocumentElement().getNamespaceURI();
            if (namespace == null) throw new Rejected(Reason.FORMAT);
            xml = new WordXml(namespace);
            styles = new WordStyles(xml, documents.get(firstName(Role.STYLES)));
            numbering = new WordNumbering(xml, styles, documents.get(firstName(Role.NUMBERING)));
        } catch (IOException | RuntimeException | Error failure) {
            zip.close();
            throw failure;
        }
    }

    // A detached copy shares the package file and holds private trees, so a view can be resolved without touching
    // the working document.
    private WordParts(WordParts source) {
        revision = source.revision;
        mainName = source.mainName;
        directory = source.directory;
        owner = false;
        zip = source.zip;
        parser = source.parser;
        parts.addAll(source.parts);
        targets.putAll(source.targets);
        for (var entry : source.documents.entrySet()) {
            Document original = entry.getValue();
            Document copy = (Document) original.cloneNode(true);
            carryUserData(original, copy);
            documents.put(entry.getKey(), copy);
        }
        xml = source.xml;
        styles = source.styles;
        numbering = source.numbering;
    }

    WordParts detached() {
        return new WordParts(this);
    }

    private static void carryUserData(Node original, Node copy) {
        var stack = new ArrayList<Node[]>();
        stack.add(new Node[] {original, copy});
        while (!stack.isEmpty()) {
            Node[] pair = stack.removeLast();
            if (pair[0] instanceof Element) WordIdentityData.copy(pair[0], pair[1]);
            Node leftChild = pair[0].getFirstChild();
            Node rightChild = pair[1].getFirstChild();
            while (leftChild != null && rightChild != null) {
                stack.add(new Node[] {leftChild, rightChild});
                leftChild = leftChild.getNextSibling();
                rightChild = rightChild.getNextSibling();
            }
        }
    }

    private static DocumentBuilder newParser() throws IOException {
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            return builder;
        } catch (ParserConfigurationException unavailable) {
            throw new IOException("Secure Word XML parser unavailable", unavailable);
        }
    }

    private static String mainName(OfficePackageInspection.Checked checked) throws Rejected {
        for (var relationship : checked.relationships()) {
            if (relationship.origin() instanceof OfficePackageInspection.RelationshipOrigin.Root
                    && "officeDocument".equals(role(relationship.type()))
                    && relationship.target() instanceof OfficePackageInspection.RelationshipTarget.Internal internal) {
                return name(internal.target());
            }
        }
        throw new Rejected(Reason.FORMAT);
    }

    private static String name(URI target) {
        String path = target.getPath();
        return path.startsWith("/") ? path.substring(1) : path;
    }

    private static String role(URI type) {
        String text = type.toString();
        return text.substring(text.lastIndexOf('/') + 1);
    }

    private static Optional<Role> rootRole(String type) {
        return switch (type) {
            case "core-properties" -> Optional.of(Role.CORE);
            case "extended-properties" -> Optional.of(Role.EXTENDED);
            case "custom-properties" -> Optional.of(Role.CUSTOM);
            default -> Optional.empty();
        };
    }

    private static Optional<Role> mainRole(String type) {
        return switch (type) {
            case "styles" -> Optional.of(Role.STYLES);
            case "numbering" -> Optional.of(Role.NUMBERING);
            case "settings" -> Optional.of(Role.SETTINGS);
            case "comments" -> Optional.of(Role.COMMENTS);
            case "footnotes" -> Optional.of(Role.FOOTNOTES);
            case "endnotes" -> Optional.of(Role.ENDNOTES);
            case "header" -> Optional.of(Role.HEADER);
            case "footer" -> Optional.of(Role.FOOTER);
            default -> Optional.empty();
        };
    }

    private void collect(OfficePackageInspection.Checked checked) {
        String mainUri = "/" + mainName;
        parts.add(new Part(mainName, Role.MAIN, ""));
        for (var relationship : checked.relationships()) {
            boolean root = relationship.origin() instanceof OfficePackageInspection.RelationshipOrigin.Root;
            boolean fromMain = relationship.origin() instanceof OfficePackageInspection.RelationshipOrigin.Part part
                    && part.part().toString().equals(mainUri);
            if (fromMain && relationship.target() instanceof OfficePackageInspection.RelationshipTarget.External link) {
                targets.put(relationship.id(), link.target().toString());
            }
            if (!(relationship.target() instanceof OfficePackageInspection.RelationshipTarget.Internal internal)) {
                continue;
            }
            String type = role(relationship.type());
            Optional<Role> found = root ? rootRole(type) : fromMain ? mainRole(type) : Optional.empty();
            String partName = name(internal.target());
            if (found.isPresent() && zip.getEntry(partName) != null && !known(partName)) {
                parts.add(new Part(partName, found.get(), relationship.id()));
            }
        }
    }

    private boolean known(String partName) {
        for (Part part : parts) {
            if (part.name().equals(partName)) return true;
        }
        return false;
    }

    private Document parse(String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) throw new Rejected(Reason.FORMAT);
        try (InputStream input = zip.getInputStream(entry)) {
            return parser.parse(input);
        } catch (SAXException invalid) {
            throw new Rejected(Reason.FORMAT);
        }
    }

    private String firstName(Role role) {
        for (Part part : parts) {
            if (part.role() == role) return part.name();
        }
        return "";
    }

    Revision revision() {
        return revision;
    }

    WordXml xml() {
        return xml;
    }

    WordStyles styles() {
        return styles;
    }

    WordNumbering numbering() {
        return numbering;
    }

    String mainName() {
        return mainName;
    }

    String directory() {
        return directory;
    }

    List<Part> parts() {
        return List.copyOf(parts);
    }

    Optional<Part> first(Role role) {
        for (Part part : parts) {
            if (part.role() == role) return Optional.of(part);
        }
        return Optional.empty();
    }

    @Nullable
    Document document(String name) {
        return documents.get(name);
    }

    Document main() {
        Document main = documents.get(mainName);
        if (main == null) throw new IllegalStateException("main part missing");
        return main;
    }

    Element body() throws Rejected {
        Element body = xml.child(main().getDocumentElement(), "body");
        if (body == null) throw new Rejected(Reason.FORMAT);
        return body;
    }

    String hyperlinkTarget(String relationshipId) {
        return targets.getOrDefault(relationshipId, "");
    }

    @Nullable
    String nameOf(Node node) {
        Document document = node.getNodeType() == Node.DOCUMENT_NODE ? (Document) node : node.getOwnerDocument();
        for (var entry : documents.entrySet()) {
            if (entry.getValue() == document) return entry.getKey();
        }
        return null;
    }

    void touch(Node node) {
        String name = nameOf(node);
        if (name != null) modified.add(name);
    }

    Document newDocument() {
        return parser.newDocument();
    }

    // A new part needs its content type, its owner link and its own tree before any node can be written into it.
    Element ensure(
            Role role,
            String partName,
            String rootNamespace,
            String rootName,
            String contentType,
            String relationshipType)
            throws IOException {
        Optional<Part> existing = first(role);
        if (existing.isPresent()) {
            Document document = documents.get(existing.get().name());
            if (document == null) throw new Rejected(Reason.SELF_CHECK);
            modified.add(existing.get().name());
            return document.getDocumentElement();
        }
        Document document = parser.newDocument();
        Element root = document.createElementNS(rootNamespace, rootName);
        document.appendChild(root);
        documents.put(partName, document);
        String relationshipId = register(role, partName, contentType, relationshipType);
        parts.add(new Part(partName, role, relationshipId));
        modified.add(partName);
        added.add(partName);
        return root;
    }

    private String register(Role role, String partName, String contentType, String relationshipType)
            throws IOException {
        boolean rootOwned = role == Role.CORE || role == Role.EXTENDED || role == Role.CUSTOM;
        String relationshipsName = rootOwned
                ? ROOT_RELATIONSHIPS
                : directory + "_rels/" + mainName.substring(directory.length()) + ".rels";
        Document types = typesDocument();
        Element override = types.createElementNS(TYPES_NAMESPACE, "Override");
        override.setAttribute("PartName", "/" + partName);
        override.setAttribute("ContentType", contentType);
        types.getDocumentElement().appendChild(override);
        modified.add(TYPES);
        Document relationships = documents.get(relationshipsName);
        if (relationships == null) {
            if (zip.getEntry(relationshipsName) != null) {
                relationships = parse(relationshipsName);
            } else {
                relationships = parser.newDocument();
                relationships.appendChild(relationships.createElementNS(RELATIONSHIPS_NAMESPACE, "Relationships"));
                added.add(relationshipsName);
            }
            documents.put(relationshipsName, relationships);
        }
        Set<String> used = new HashSet<>();
        Element relationshipsRoot = relationships.getDocumentElement();
        for (Node node = relationshipsRoot.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) used.add(element.getAttribute("Id"));
        }
        int counter = 1;
        while (used.contains("rId" + counter)) counter++;
        String id = "rId" + counter;
        Element link = relationships.createElementNS(RELATIONSHIPS_NAMESPACE, "Relationship");
        link.setAttribute("Id", id);
        link.setAttribute("Type", relationshipType);
        link.setAttribute("Target", rootOwned ? partName : partName.substring(directory.length()));
        relationshipsRoot.appendChild(link);
        modified.add(relationshipsName);
        insertedLinks.add(new Relation(rootOwned ? "/" : "/" + mainName, id, relationshipType, false, "/" + partName));
        return id;
    }

    private Document typesDocument() throws IOException {
        Document types = documents.get(TYPES);
        if (types == null) {
            types = parse(TYPES);
            documents.put(TYPES, types);
        }
        return types;
    }

    Delta delta() {
        var touched = new ArrayList<String>();
        for (String name : modified) {
            if (!added.contains(name)) touched.add(name);
        }
        return new Delta(touched, List.copyOf(added), List.of(), List.copyOf(insertedLinks), List.of());
    }

    // The saver overlays only the parts the delta names, so the emission carries nothing else.
    void write(OutputStream output) throws IOException {
        try (var destination = new ZipOutputStream(output)) {
            for (String name : modified) {
                Document document = documents.get(name);
                if (document == null) throw new Rejected(Reason.SELF_CHECK);
                ZipEntry entry = new ZipEntry(name);
                entry.setTimeLocal(OfficeDocumentEditing.ENTRY_TIME);
                destination.putNextEntry(entry);
                transformer(false).transform(new DOMSource(document), new StreamResult(destination));
                destination.closeEntry();
            }
        } catch (TransformerException failure) {
            throw new Rejected(Reason.SELF_CHECK);
        }
    }

    String fragment(Element element) throws IOException {
        var writer = new StringWriter();
        try {
            transformer(true).transform(new DOMSource(element), new StreamResult(writer));
        } catch (TransformerException failure) {
            throw new Rejected(Reason.FORMAT);
        }
        return writer.toString();
    }

    private static Transformer transformer(boolean fragment) throws TransformerException {
        var factory = TransformerFactory.newDefaultInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        Transformer transformer = factory.newTransformer();
        if (fragment) transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        return transformer;
    }

    @Override
    public void close() throws IOException {
        if (owner) zip.close();
    }
}
