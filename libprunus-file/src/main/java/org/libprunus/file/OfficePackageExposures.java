package org.libprunus.file;

import java.net.URI;
import java.util.EnumSet;
import java.util.List;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.libprunus.file.OfficePackageInspection.Exposure;

final class OfficePackageExposures {
    private static final int INSTRUCTION_PREFIX_CHARACTERS = 64;
    private final EnumSet<Exposure> present = EnumSet.noneOf(Exposure.class);
    private boolean awaitingInstruction;

    void relationship(URI type, OfficePackageInspection.RelationshipTarget target) {
        String name = type.toString();
        switch (target) {
            case OfficePackageInspection.RelationshipTarget.External ignored ->
                present.add(
                        OfficeOpc.isRelationshipType(name, "image") ? Exposure.EXTERNAL_IMAGE : Exposure.EXTERNAL_LINK);
            case OfficePackageInspection.RelationshipTarget.Internal ignored -> {
                if (OfficeOpc.isRelationshipType(name, "externalLink")) present.add(Exposure.EXTERNAL_LINK);
            }
        }
        if (OfficeOpc.isRelationshipType(name, "oleObject") || OfficeOpc.isRelationshipType(name, "package")) {
            present.add(Exposure.EMBEDDED_OLE);
        }
    }

    void member(String memberIdentity) {
        if (memberIdentity.startsWith("embeddings/") || memberIdentity.contains("/embeddings/")) {
            present.add(Exposure.EMBEDDED_OLE);
        }
    }

    void element(XMLStreamReader reader) {
        awaitingInstruction = false;
        String namespace = reader.getNamespaceURI();
        switch (reader.getLocalName()) {
            case "OLEObject" -> {
                if (OfficeOpc.VML_OFFICE_NAMESPACE.equals(namespace)) present.add(Exposure.EMBEDDED_OLE);
            }
            case "oleObj", "oleObject", "oleLink" -> present.add(Exposure.EMBEDDED_OLE);
            case "ddeLink" -> present.add(Exposure.DDE);
            case "instrText" -> awaitingInstruction = OfficeFileDetector.Kind.WORD.isMainNamespace(namespace);
            case "fldSimple" -> {
                if (OfficeFileDetector.Kind.WORD.isMainNamespace(namespace)) {
                    String instruction = reader.getAttributeValue(namespace, "instr");
                    if (instruction != null
                            && startsWithDynamicDataExchangeInstruction(instruction, instruction.length())) {
                        present.add(Exposure.DDE);
                    }
                }
            }
            default -> {}
        }
    }

    void text(XMLStreamReader reader) throws XMLStreamException {
        if (!awaitingInstruction) return;
        awaitingInstruction = false;
        char[] prefix = new char[Math.min(reader.getTextLength(), INSTRUCTION_PREFIX_CHARACTERS)];
        int copied = reader.getTextCharacters(0, prefix, 0, prefix.length);
        if (startsWithDynamicDataExchangeInstruction(new String(prefix, 0, copied), copied)) {
            present.add(Exposure.DDE);
        }
    }

    List<Exposure> inEnumOrder() {
        return List.copyOf(present);
    }

    private static boolean startsWithDynamicDataExchangeInstruction(CharSequence text, int length) {
        int start = 0;
        while (start < length && Character.isWhitespace(text.charAt(start))) start++;
        int end = start;
        while (end < length && Character.isLetter(text.charAt(end))) end++;
        String token = text.subSequence(start, end).toString();
        return "DDE".equalsIgnoreCase(token) || "DDEAUTO".equalsIgnoreCase(token);
    }
}
