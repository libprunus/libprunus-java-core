package org.libprunus.document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.stream.XMLEventFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.Attribute;
import javax.xml.stream.events.StartElement;
import javax.xml.stream.events.XMLEvent;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.io.output.CloseShieldOutputStream;
import org.libprunus.document.OfficeDocumentEditing.Delta;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.opc.OfficeContentTypes;

final class OfficePackageWriting {
    private static final int COPY_BUFFER_BYTES = 8192;

    private OfficePackageWriting() {}

    // Parts the delta does not name come from the original package, never from the serializer's emission.
    static void overlay(Path original, Path emission, Delta delta, OutputStream sink, BooleanSupplier cancelled)
            throws IOException {
        Set<String> touched = Set.copyOf(delta.touched());
        Set<String> added = Set.copyOf(delta.added());
        Set<String> removed = Set.copyOf(delta.removed());
        var emitted = new HashSet<String>();
        try (var base = new ZipFile(original.toFile());
                var fresh = new ZipFile(emission.toFile());
                var zip = new OfficeDocumentEditing.FixedTimeZip(CloseShieldOutputStream.wrap(sink))) {
            for (var entry : Collections.list(base.entries())) {
                String name = entry.getName();
                if (removed.contains(name)) continue;
                if (touched.contains(name)) {
                    ZipEntry replacement = fresh.getEntry(name);
                    if (replacement == null) throw new Rejected(Reason.SELF_CHECK);
                    put(zip, fresh, replacement, cancelled);
                } else {
                    put(zip, base, entry, cancelled);
                }
            }
            for (var entry : Collections.list(fresh.entries())) {
                if (!added.contains(entry.getName())) continue;
                put(zip, fresh, entry, cancelled);
                emitted.add(entry.getName());
            }
        }
        if (!emitted.equals(added)) throw new Rejected(Reason.SELF_CHECK);
    }

    static void retype(Path original, String mainPart, String contentType, OutputStream sink, BooleanSupplier cancelled)
            throws IOException {
        boolean retyped = false;
        try (var base = new ZipFile(original.toFile());
                var zip = new OfficeDocumentEditing.FixedTimeZip(CloseShieldOutputStream.wrap(sink))) {
            for (var entry : Collections.list(base.entries())) {
                if (!OfficeContentTypes.MEMBER.equals(entry.getName())) {
                    put(zip, base, entry, cancelled);
                    continue;
                }
                byte[] types;
                try (var input = base.getInputStream(entry)) {
                    types = retypedContentTypes(input, mainPart, contentType);
                }
                if (types.length == 0) throw new Rejected(Reason.FORMAT);
                zip.putArchiveEntry(new ZipArchiveEntry(entry.getName()));
                zip.write(types);
                zip.closeArchiveEntry();
                retyped = true;
            }
        }
        if (!retyped) throw new Rejected(Reason.FORMAT);
    }

    // An empty result means no override names the main part, so the type cannot be changed by itself.
    private static byte[] retypedContentTypes(InputStream input, String mainPart, String contentType)
            throws IOException {
        var events = XMLEventFactory.newDefaultFactory();
        var buffer = new ByteArrayOutputStream();
        boolean replaced = false;
        try {
            var reader = OfficeContentTypes.inputFactory().createXMLEventReader(input);
            var writer = XMLOutputFactory.newDefaultFactory().createXMLEventWriter(buffer, "UTF-8");
            while (reader.hasNext()) {
                XMLEvent event = reader.nextEvent();
                if (event.isStartElement() && names(event.asStartElement(), mainPart)) {
                    StartElement start = event.asStartElement();
                    var attributes = new ArrayList<Attribute>();
                    for (var iterator = start.getAttributes(); iterator.hasNext(); ) {
                        Attribute attribute = iterator.next();
                        attributes.add(
                                "ContentType".equals(attribute.getName().getLocalPart())
                                        ? events.createAttribute(attribute.getName(), contentType)
                                        : attribute);
                    }
                    event = events.createStartElement(start.getName(), attributes.iterator(), start.getNamespaces());
                    replaced = true;
                }
                writer.add(event);
            }
            writer.flush();
        } catch (XMLStreamException malformed) {
            throw new Rejected(Reason.SELF_CHECK);
        }
        return replaced ? buffer.toByteArray() : new byte[0];
    }

    private static boolean names(StartElement element, String mainPart) {
        if (!"Override".equals(element.getName().getLocalPart())) return false;
        Attribute partName = element.getAttributeByName(new QName(XMLConstants.NULL_NS_URI, "PartName"));
        if (partName == null) return false;
        String named = URI.create(partName.getValue()).normalize().toString();
        return named.equalsIgnoreCase(mainPart);
    }

    private static void put(ZipArchiveOutputStream zip, ZipFile source, ZipEntry entry, BooleanSupplier cancelled)
            throws IOException {
        zip.putArchiveEntry(new ZipArchiveEntry(entry.getName()));
        if (!entry.isDirectory()) {
            try (var input = source.getInputStream(entry)) {
                byte[] buffer = new byte[COPY_BUFFER_BYTES];
                int size;
                while ((size = input.read(buffer)) >= 0) {
                    if (cancelled.getAsBoolean()) throw new Rejected(Reason.CANCELLED);
                    zip.write(buffer, 0, size);
                }
            }
        }
        zip.closeArchiveEntry();
    }
}
