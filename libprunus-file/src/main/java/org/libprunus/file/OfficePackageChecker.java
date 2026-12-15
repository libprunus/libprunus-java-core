package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Stage.PACKAGE;
import static org.libprunus.file.OfficePackageAbort.*;
import static org.libprunus.file.OfficePartName.UNREADABLE_RELATIONSHIPS;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.OptionalLong;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.apache.commons.compress.archivers.zip.ZipFile;

final class OfficePackageChecker {
    private final OfficeFileDetector.Kind kind;
    private final OfficePackageRequest.Format format;
    private final FileInspectionBudget budget;
    private final Runnable checkpoint;

    private OfficePackageChecker(
            OfficeFileDetector.Kind kind,
            FileInspectionBudget budget,
            Runnable checkpoint,
            OfficePackageRequest.Format format) {
        this.kind = kind;
        this.format = format;
        this.budget = budget;
        this.checkpoint = checkpoint;
    }

    static OfficePackageInspection inspect(OfficePackageRequest request) throws IOException {
        FileInspectionBudget budget = request.limits().newBudget(request.maximumExpandedBytes());
        var checker = new OfficePackageChecker(request.kind(), budget, request::checkCancelled, request.format());
        try {
            return checker.check(request.input(), request.maximumXmlDepth(), request.maximumXmlNodes());
        } catch (OfficePackageAbort stopped) {
            stopped.logRefusal();
            return stopped.result();
        } catch (FileInspectionBudget.Exceeded exhausted) {
            return exhausted.refuse(PACKAGE).officeResult();
        }
    }

    static void checkFormat(
            Path file, OfficeFileDetector.Kind kind, OfficePackageRequest.Format format, FileInspectionBudget budget)
            throws IOException {
        var checker = new OfficePackageChecker(kind, budget, () -> {}, format);
        try {
            checker.check(file, budget.maximumOfficeXmlDepth(), OptionalLong.empty());
        } catch (OfficePackageAbort.Refused stopped) {
            stopped.logRefusal();
            throw stopped;
        }
    }

    private OfficePackageInspection.Checked check(Path file, int maximumXmlDepth, OptionalLong maximumXmlNodes)
            throws IOException {
        checkpoint.run();
        try (FileInspectionInput input = new FileInspectionInput(file, budget, checkpoint)) {
            byte[] prefix = new byte[Long.BYTES];
            require(input.size() >= Integer.BYTES, FORMAT);
            int length = (int) Math.min(input.size(), prefix.length);
            input.readFully(0, prefix, 0, length);
            if (length == prefix.length && CompoundFileHeader.hasSignature(prefix)) {
                boolean encrypted = OfficeEncryption.encrypted(input, budget);
                checkpoint.run();
                throw OfficePackageAbort.refused(encrypted ? ENCRYPTED : FORMAT);
            }
            int signature = LittleEndian.int32(prefix, 0);
            require(
                    signature == OfficeZipRecords.LOCAL_SIGNATURE || signature == OfficeZipRecords.END_SIGNATURE,
                    FORMAT);
            budget.enterContainer();
            try {
                return checkZip(input, maximumXmlDepth, maximumXmlNodes);
            } finally {
                budget.leaveContainer();
            }
        }
    }

    private OfficePackageInspection.Checked checkZip(
            FileInspectionInput input, int maximumXmlDepth, OptionalLong maximumXmlNodes) throws IOException {
        var validated = OfficeZipDirectory.validate(input, budget);
        checkpoint.run();
        try (OfficeZipChannel channel = new OfficeZipChannel(input, validated)) {
            try (ZipFile zip = openZip(channel)) {
                checkpoint.run();
                OfficePackageMemberNames members = new OfficeZipEntryBinding(input).verify(zip, validated.directory());
                var contents = new OfficeZipContents(zip, budget, checkpoint);
                var xml = new OfficePackageXml(checkpoint, maximumXmlDepth, maximumXmlNodes);
                return checkParts(members, contents, xml);
            } catch (OfficePackageAbort stopped) {
                channel.verifyReadable();
                throw stopped;
            }
        }
    }

    private static ZipFile openZip(OfficeZipChannel channel) {
        try {
            return ZipFile.builder()
                    .setSeekableByteChannel(channel)
                    .setCharset(StandardCharsets.UTF_8)
                    .setUseUnicodeExtraFields(true)
                    .setIgnoreLocalFileHeader(false)
                    .get();
        } catch (IOException | IllegalArgumentException malformed) {
            throw OfficePackageAbort.refused(INCONSISTENT_ENTRY);
        }
    }

    private OfficePackageInspection.Checked checkParts(
            OfficePackageMemberNames members, OfficeZipContents contents, OfficePackageXml xml) {
        OfficeZipMember typesMember = members.contentTypes();
        if (typesMember == null) throw OfficePackageAbort.refused(FORMAT);
        OfficeZipMember rootRelationships = members.find(OfficePartName.ROOT_RELATIONSHIPS);
        if (rootRelationships == null) throw OfficePackageAbort.refused(UNREADABLE_RELATIONSHIPS);

        var types = OfficePackageContentTypes.withMaximumEntries(budget.maximumOfficeContentTypeEntries());
        contents.read(typesMember, input -> xml.read(input, OfficePackageXml.Form.CONTENT_TYPES, types::readElement));

        var exposures = new OfficePackageExposures();
        var relationships = new OfficePackageRelationships(members, types, kind, exposures, budget);
        relationships.readRequiredRoot(xml, contents, rootRelationships);
        String mainDocumentIdentity = relationships.requiredMainDocumentIdentity();
        String mainType = types.requiredTypeOf(mainDocumentIdentity);
        require(kind.mainContentType(format).filter(mainType::equalsIgnoreCase).isPresent(), FORMAT);

        for (var namedMember : members.inCentralOrder()) {
            checkpoint.run();
            String memberIdentity = namedMember.getKey();
            OfficeZipMember member = namedMember.getValue();
            exposures.member(memberIdentity);
            if (OfficePartName.isRelationships(memberIdentity)) {
                relationships.verifySource(memberIdentity);
            } else if (member != typesMember) {
                OfficeZipMember partRelationships = members.find(OfficePartName.relationshipsFor(memberIdentity));
                if (partRelationships != null) {
                    var sourcePart = new OfficePackageRelationships.PartRelationships(
                            memberIdentity,
                            OfficePartName.partUri(member.entry().getName()),
                            partRelationships);
                    relationships.readPart(xml, contents, sourcePart);
                }
            }
        }

        for (var namedMember : members.inCentralOrder()) {
            checkpoint.run();
            String memberIdentity = namedMember.getKey();
            OfficeZipMember member = namedMember.getValue();
            if (!OfficePartName.isPart(memberIdentity)) continue;
            if (OfficePackageContentTypes.isXmlPart(types.requiredTypeOf(memberIdentity))
                    || OfficeOpc.readByName(kind, mainDocumentIdentity, memberIdentity)) {
                var elements = new PartElements(memberIdentity, mainDocumentIdentity, relationships, exposures);
                contents.read(member, input -> xml.read(input, OfficePackageXml.Form.PART, elements, elements::text));
            } else {
                contents.drain(member);
            }
        }
        checkpoint.run();
        return new OfficePackageInspection.Checked(
                relationships.inventory(),
                contents.expandedBytes(),
                relationships.saveMode(),
                relationships.namespace(),
                exposures.inEnumOrder(),
                relationships.vbaProject());
    }

    private final class PartElements implements OfficePackageXml.Elements {
        private final String memberIdentity;
        private final String mainDocumentIdentity;
        private final OfficePackageRelationships relationships;
        private final OfficePackageExposures exposures;

        PartElements(
                String memberIdentity,
                String mainDocumentIdentity,
                OfficePackageRelationships relationships,
                OfficePackageExposures exposures) {
            this.memberIdentity = memberIdentity;
            this.mainDocumentIdentity = mainDocumentIdentity;
            this.relationships = relationships;
            this.exposures = exposures;
        }

        @Override
        public void start(XMLStreamReader reader, int depth) {
            if (depth == 1 && memberIdentity.equals(mainDocumentIdentity)) {
                String namespace = reader.getNamespaceURI();
                require(kind.root.equals(reader.getLocalName()) && kind.isMainNamespace(namespace), FORMAT);
                if (kind == OfficeFileDetector.Kind.SPREADSHEET
                        && !kind.transitionalNamespace().equals(namespace)) {
                    relationships.strictWorkbook();
                }
            }
            relationships.verifyReferences(reader, memberIdentity);
            exposures.element(reader);
        }

        void text(XMLStreamReader reader) throws XMLStreamException {
            exposures.text(reader);
        }
    }
}
