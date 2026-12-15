package org.libprunus.file;

import static org.libprunus.file.LittleEndian.unsignedInt;
import static org.libprunus.file.LittleEndian.unsignedShort;
import static org.libprunus.file.OfficePackageAbort.INCONSISTENT_ENTRY;
import static org.libprunus.file.OfficePackageAbort.require;
import static org.libprunus.file.OfficeZipDirectory.*;
import static org.libprunus.file.OfficeZipRecords.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.apache.commons.compress.archivers.zip.GeneralPurposeBit;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

final class OfficeZipEntryBinding {
    private static final int LOCAL_FLAGS_OFFSET = 6;
    private static final int LOCAL_METHOD_OFFSET = 8;
    private static final int LOCAL_CHECKSUM_OFFSET = 14;
    private static final int LOCAL_NAME_LENGTH_OFFSET = 26;
    private static final int LOCAL_EXTRA_LENGTH_OFFSET = 28;

    private final FileInspectionInput input;
    private final ByteBuffer localHeader =
            ByteBuffer.allocate(LOCAL_RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private final byte[] nameBuffer = new byte[4096];
    private final GeneralPurposeBit supportedFlags = new GeneralPurposeBit();
    private final byte[] encodedFlags = new byte[Short.BYTES];
    private final OfficeZipExtraFields extra = new OfficeZipExtraFields();

    OfficeZipEntryBinding(FileInspectionInput input) {
        this.input = input;
    }

    OfficePackageMemberNames verify(ZipFile zip, OfficeZipDirectory directory) throws IOException {
        var names = new OfficePackageMemberNames();
        var centralEntries = zip.getEntries();
        directory.readRecords(
                input, (header, offset) -> verifyCentralEntry(centralEntries.nextElement(), header, offset, names));

        var physicalEntries = zip.getEntriesInPhysicalOrder();
        if (physicalEntries.hasMoreElements()) {
            ZipArchiveEntry entry = physicalEntries.nextElement();
            require(entry.getLocalHeaderOffset() == 0, INCONSISTENT_ENTRY);
            while (physicalEntries.hasMoreElements()) {
                ZipArchiveEntry next = physicalEntries.nextElement();
                localEntry(entry, next.getLocalHeaderOffset());
                entry = next;
            }
            localEntry(entry, directory.start());
        } else {
            require(directory.start() == 0, INCONSISTENT_ENTRY);
        }
        return names;
    }

    private void verifyCentralEntry(
            ZipArchiveEntry entry, ByteBuffer header, long offset, OfficePackageMemberNames names) throws IOException {
        byte[] rawName = entry.getRawName();
        var member = OfficeZipMember.supported(entry, supportedFlags, encodedFlags);
        long extraOffset = offset + CENTRAL_RECORD_BYTES + rawName.length;
        var fields = extra.read(input, extraOffset, unsignedShort(header, CENTRAL_EXTRA_LENGTH_OFFSET));
        fields.verifyCentralSizes(header, entry);
        if (!entry.getGeneralPurposeBit().usesUTF8ForNames()) {
            String centralUnicode = extra.unicodeName(fields, rawName);
            require(centralUnicode == null || centralUnicode.equals(entry.getName()), INCONSISTENT_ENTRY);
        }
        names.add(member, extra.decode(ByteBuffer.wrap(rawName)));
    }

    private void localEntry(ZipArchiveEntry entry, long nextOffset) throws IOException {
        long start = entry.getLocalHeaderOffset();
        long span = nextOffset - start;
        require(span >= LOCAL_RECORD_BYTES, INCONSISTENT_ENTRY);
        input.readFully(start, localHeader.array(), 0, LOCAL_RECORD_BYTES);
        byte[] rawName = entry.getRawName();
        int nameLength = unsignedShort(localHeader, LOCAL_NAME_LENGTH_OFFSET);
        int extraLength = unsignedShort(localHeader, LOCAL_EXTRA_LENGTH_OFFSET);
        long checksum = unsignedInt(localHeader, LOCAL_CHECKSUM_OFFSET);
        GeneralPurposeBit flags = entry.getGeneralPurposeBit();
        boolean described = flags.usesDataDescriptor();
        require(
                nameLength == rawName.length
                        && localHeader.getInt(0) == LOCAL_SIGNATURE
                        && unsignedShort(localHeader, LOCAL_FLAGS_OFFSET) == entry.getRawFlag()
                        && unsignedShort(localHeader, LOCAL_METHOD_OFFSET) == entry.getMethod()
                        && (checksum == entry.getCrc() || (described && checksum == 0)),
                INCONSISTENT_ENTRY);

        int metadataLength = nameLength + extraLength;
        long metadataAndDescriptorSpace = span - LOCAL_RECORD_BYTES - entry.getCompressedSize();
        OfficeZipDescriptor descriptor = null;
        if (described) {
            if (metadataAndDescriptorSpace >= metadataLength) {
                descriptor = OfficeZipDescriptor.forLength(metadataAndDescriptorSpace - metadataLength);
            }
            require(descriptor != null, INCONSISTENT_ENTRY);
        } else {
            require(metadataAndDescriptorSpace == metadataLength, INCONSISTENT_ENTRY);
        }

        long nameOffset = start + LOCAL_RECORD_BYTES;
        verifyLocalName(nameOffset, rawName);
        var fields = extra.read(input, nameOffset + nameLength, extraLength);
        fields.verifyLocalSizes(localHeader, entry);
        String unicode = flags.usesUTF8ForNames() ? null : extra.unicodeName(fields, rawName);
        String sequentialName = unicode == null ? extra.decode(ByteBuffer.wrap(rawName)) : unicode;
        require(sequentialName.equals(entry.getName()), INCONSISTENT_ENTRY);

        if (descriptor != null) verifyDescriptor(entry, nextOffset - descriptor.length(), descriptor);
    }

    private void verifyLocalName(long offset, byte[] rawName) throws IOException {
        for (int copied = 0; copied < rawName.length; ) {
            int length = Math.min(nameBuffer.length, rawName.length - copied);
            input.readFully(offset + copied, nameBuffer, 0, length);
            require(Arrays.equals(rawName, copied, copied + length, nameBuffer, 0, length), INCONSISTENT_ENTRY);
            copied += length;
        }
    }

    private void verifyDescriptor(ZipArchiveEntry entry, long offset, OfficeZipDescriptor descriptor)
            throws IOException {
        input.readFully(offset, localHeader.array(), 0, descriptor.length());
        int marker = localHeader.getInt(0);
        require((marker == DESCRIPTOR_SIGNATURE) == descriptor.signed(), INCONSISTENT_ENTRY);
        int checksumOffset = descriptor.checksumOffset();
        require(unsignedInt(localHeader, checksumOffset) == entry.getCrc(), INCONSISTENT_ENTRY);
        int sizes = checksumOffset + Integer.BYTES;
        int expandedOffset = sizes + descriptor.sizeWidth();
        long compressed;
        long expanded;
        if (descriptor.zip64()) {
            compressed = localHeader.getLong(sizes);
            expanded = localHeader.getLong(expandedOffset);
            int expandedSizeLowWord = (int) expanded;
            require(
                    expandedSizeLowWord != LOCAL_SIGNATURE && expandedSizeLowWord != CENTRAL_SIGNATURE,
                    INCONSISTENT_ENTRY);
        } else {
            compressed = unsignedInt(localHeader, sizes);
            expanded = unsignedInt(localHeader, expandedOffset);
        }
        require(compressed == entry.getCompressedSize() && expanded == entry.getSize(), INCONSISTENT_ENTRY);
    }
}
