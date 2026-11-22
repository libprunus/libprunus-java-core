package org.libprunus.file;

import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class OfficePackageArchive {
    private static final int DESCRIBED_FLAG = 0x8;
    private static final int DESCRIPTOR_LENGTH = 12;
    private static final int WIDE_DESCRIPTOR_LENGTH = 20;
    private static final int DESCRIPTOR_SIGNATURE_LENGTH = 4;

    private OfficePackageArchive() {}

    record Member(long size, long compressedSize, long checksum, int method) {}

    private record Directory(long end, Map<String, Long> localOffsets) {}

    private record Span(long start, long dataLength, boolean described) {}

    static InputStream nonClosing(InputStream source) {
        return new FilterInputStream(source) {
            @Override
            public void close() {}
        };
    }

    static void drain(InputStream input, byte[] buffer) throws IOException {
        while (input.read(buffer) >= 0) {}
    }

    static Map<String, Long> centralDirectory(
            FileInspectionInput input, FileInspectionBudget budget, Map<String, Member> members) throws IOException {
        Map<Long, Directory> verifiedDirectories = new HashMap<>();
        byte[] endRecord = new byte[22];
        byte[] tail = new byte[4117];
        long scanEnd = input.size();
        long lowest = Math.max(0, input.size() - 65557);
        while (scanEnd > lowest) {
            long scanStart = Math.max(lowest, scanEnd - tail.length);
            int length = (int) (scanEnd - scanStart);
            input.readFully(scanStart, tail, 0, length);
            for (int offset = length - 22; offset >= 0; offset--) {
                budget.consumeWork();
                if (littleEndianInt(tail, offset) == 0x06054b50
                        && scanStart + offset + 22 + unsignedShort(tail, offset + 20) == input.size()) {
                    System.arraycopy(tail, offset, endRecord, 0, 22);
                    try {
                        return validateDirectory(
                                input, budget, members, scanStart + offset, endRecord, verifiedDirectories);
                    } catch (EOFException invalidCandidate) {
                        // A ZIP comment may contain another end-record signature.
                    }
                }
            }
            scanEnd = scanStart + 21;
            if (scanStart == lowest) break;
        }
        throw invalidStructure();
    }

    private static Map<String, Long> validateDirectory(
            FileInspectionInput input,
            FileInspectionBudget budget,
            Map<String, Member> members,
            long end,
            byte[] endRecord,
            Map<Long, Directory> verifiedDirectories)
            throws IOException {
        require(unsignedShort(endRecord, 4) == 0 && unsignedShort(endRecord, 6) == 0);
        long count = unsignedShort(endRecord, 10);
        require(count == unsignedShort(endRecord, 8));
        long offset = Integer.toUnsignedLong(littleEndianInt(endRecord, 16));
        long size = Integer.toUnsignedLong(littleEndianInt(endRecord, 12));
        if (count == 0xffff || offset == 0xffffffffL || size == 0xffffffffL) {
            byte[] locator = new byte[20];
            input.readFully(end - 20, locator, 0, locator.length);
            require(littleEndianInt(locator, 0) == 0x07064b50
                    && littleEndianInt(locator, 4) == 0
                    && littleEndianInt(locator, 16) == 1);
            long record = longInteger(locator, 8);
            require(record >= 0 && record <= end - 76);
            byte[] extended = new byte[56];
            input.readFully(record, extended, 0, extended.length);
            require(littleEndianInt(extended, 0) == 0x06064b50
                    && longInteger(extended, 4) >= 44
                    && longInteger(extended, 4) == end - 20 - record - 12
                    && littleEndianInt(extended, 16) == 0
                    && littleEndianInt(extended, 20) == 0);
            count = longInteger(extended, 32);
            require(count >= 0 && count == longInteger(extended, 24));
            offset = longInteger(extended, 48);
            size = longInteger(extended, 40);
            end = record;
        }
        require(count == members.size() && offset >= 0 && offset <= end && size == end - offset);
        Directory verified = verifiedDirectories.get(offset);
        if (verified == null) {
            verified = directory(input, budget, members, count, offset, end);
            verifiedDirectories.put(offset, verified);
        }
        require(verified.end() == end);
        return verified.localOffsets();
    }

    private static Directory directory(
            FileInspectionInput input,
            FileInspectionBudget budget,
            Map<String, Member> members,
            long count,
            long offset,
            long end)
            throws IOException {
        Map<String, Long> localOffsets = new HashMap<>();
        List<Span> spans = new ArrayList<>();
        long directoryStart = offset;
        byte[] header = new byte[46];
        for (int index = 0; index < count; index++) {
            budget.consumeWork();
            require(offset <= end - 46);
            input.readFully(offset, header, 0, header.length);
            require(littleEndianInt(header, 0) == 0x02014b50);
            int nameLength = unsignedShort(header, 28);
            long length = 46L + nameLength + unsignedShort(header, 30) + unsignedShort(header, 32);
            require(length <= end - offset);
            if (nameLength > budget.remainingPhysicalBytes()) throw FileInspectionBudget.exceeded();
            byte[] name = new byte[nameLength];
            input.readFully(offset + 46, name, 0, name.length);
            String path;
            try {
                path = StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(java.nio.ByteBuffer.wrap(name))
                        .toString();
            } catch (java.nio.charset.CharacterCodingException invalidName) {
                throw new EOFException("Invalid ZIP member name");
            }
            String key = OfficePackageMetadata.key(path);
            Member member = members.get(key);
            if (member == null || localOffsets.containsKey(key)) throw invalidStructure();
            long[] attributes = extendedAttributes(input, budget, offset + 46 + nameLength, header);
            require(member.size() == attributes[0]
                    && member.compressedSize() == attributes[1]
                    && member.checksum() == Integer.toUnsignedLong(littleEndianInt(header, 16))
                    && member.method() == unsignedShort(header, 10)
                    && attributes[2] < offset
                    && attributes[3] == 0);
            int flags = unsignedShort(header, 8);
            long headerLength = localHeader(input, budget, attributes[2], name, unsignedShort(header, 10), flags);
            spans.add(new Span(attributes[2], headerLength + attributes[1], (flags & DESCRIBED_FLAG) != 0));
            localOffsets.put(key, attributes[2]);
            offset += length;
        }
        requireTiled(spans, directoryStart);
        return new Directory(offset, localOffsets);
    }

    // Members must cover everything before the directory back to back, so no listed header hides inside other data.
    private static void requireTiled(List<Span> spans, long directoryStart) throws EOFException {
        spans.sort(Comparator.comparingLong(Span::start));
        long next = directoryStart;
        for (int index = spans.size() - 1; index >= 0; index--) {
            Span span = spans.get(index);
            long gap = next - span.start() - span.dataLength();
            require(span.described() ? descriptorFits(gap) : gap == 0);
            next = span.start();
        }
        require(next == 0);
    }

    private static boolean descriptorFits(long gap) {
        return gap == DESCRIPTOR_LENGTH
                || gap == DESCRIPTOR_LENGTH + DESCRIPTOR_SIGNATURE_LENGTH
                || gap == WIDE_DESCRIPTOR_LENGTH
                || gap == WIDE_DESCRIPTOR_LENGTH + DESCRIPTOR_SIGNATURE_LENGTH;
    }

    private static long[] extendedAttributes(
            FileInspectionInput input, FileInspectionBudget budget, long offset, byte[] header) throws IOException {
        long[] values = {
            Integer.toUnsignedLong(littleEndianInt(header, 24)),
            Integer.toUnsignedLong(littleEndianInt(header, 20)),
            Integer.toUnsignedLong(littleEndianInt(header, 42)),
            unsignedShort(header, 34)
        };
        int length = unsignedShort(header, 30);
        boolean needed =
                values[0] == 0xffffffffL || values[1] == 0xffffffffL || values[2] == 0xffffffffL || values[3] == 0xffff;
        if (!needed) return values;
        byte[] field = new byte[4];
        byte[] wide = new byte[8];
        long end = offset + length;
        boolean found = false;
        while (offset < end) {
            budget.consumeWork();
            require(end - offset >= 4);
            input.readFully(offset, field, 0, field.length);
            int size = unsignedShort(field, 2);
            require(size <= end - offset - 4);
            if (unsignedShort(field, 0) == 1) {
                require(!found);
                found = true;
                long valueOffset = offset + 4;
                for (int index = 0; index < values.length; index++) {
                    long sentinel = index == 3 ? 0xffff : 0xffffffffL;
                    if (values[index] != sentinel) continue;
                    int width = index == 3 ? 4 : 8;
                    require(valueOffset + width <= offset + 4 + size);
                    input.readFully(valueOffset, wide, 0, width);
                    values[index] =
                            width == 4 ? Integer.toUnsignedLong(littleEndianInt(wide, 0)) : longInteger(wide, 0);
                    require(values[index] >= 0);
                    valueOffset += width;
                }
            }
            offset += 4L + size;
        }
        require(found);
        return values;
    }

    private static long localHeader(
            FileInspectionInput input, FileInspectionBudget budget, long offset, byte[] name, int method, int flags)
            throws IOException {
        budget.consumeWork();
        byte[] local = new byte[30];
        input.readFully(offset, local, 0, local.length);
        require(littleEndianInt(local, 0) == 0x04034b50
                && unsignedShort(local, 26) == name.length
                && unsignedShort(local, 8) == method
                && unsignedShort(local, 6) == flags);
        if (name.length > budget.remainingPhysicalBytes()) throw FileInspectionBudget.exceeded();
        byte[] localName = new byte[name.length];
        input.readFully(offset + 30, localName, 0, localName.length);
        require(java.util.Arrays.equals(localName, name));
        return 30L + name.length + unsignedShort(local, 28);
    }

    private static long longInteger(byte[] bytes, int offset) {
        return Integer.toUnsignedLong(littleEndianInt(bytes, offset)) | (long) littleEndianInt(bytes, offset + 4) << 32;
    }

    private static int littleEndianInt(byte[] bytes, int offset) {
        return CompoundFileSectors.littleEndianInt(bytes, offset);
    }

    private static int unsignedShort(byte[] bytes, int offset) {
        return Byte.toUnsignedInt(bytes[offset]) | Byte.toUnsignedInt(bytes[offset + 1]) << 8;
    }

    static void require(boolean valid) throws EOFException {
        if (!valid) throw invalidStructure();
    }

    private static EOFException invalidStructure() {
        return new EOFException("Invalid Office ZIP structure");
    }
}
