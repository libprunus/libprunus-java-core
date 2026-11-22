package org.libprunus.file.fixture

final class ZipStructureFixtures {
    enum Region { END, CENTRAL, LOCAL, LOCATOR, RECORD }

    static byte[] patched(byte[] bytes, List<List<Object>> patches) {
        patches.each { region, offset, width, value ->
            int base = switch (region as Region) {
                case Region.END -> bytes.length - 22
                case Region.CENTRAL -> OfficeCandidateFixtures.centralOffset(bytes)
                case Region.LOCAL -> 0
                case Region.LOCATOR -> bytes.length - 42
                case Region.RECORD -> bytes.length - 98
            }
            BinaryPatches.patched(bytes, base + (int) offset, (int) width, (long) value)
        }
        bytes
    }

    static byte[] centralHeader(long size, long compressedSize, long offset, int disk, int extraLength) {
        byte[] header = new byte[46]
        BinaryPatches.patched(header, 24, 4, size)
        BinaryPatches.patched(header, 20, 4, compressedSize)
        BinaryPatches.patched(header, 42, 4, offset)
        BinaryPatches.patched(header, 34, 2, disk)
        BinaryPatches.patched(header, 30, 2, extraLength)
        header
    }

    static byte[] zip64ExtraField(int declaredSize, List<Long> values) {
        byte[] field = new byte[4 + declaredSize]
        BinaryPatches.patched(field, 0, 2, 1)
        BinaryPatches.patched(field, 2, 2, declaredSize)
        values.eachWithIndex { value, index -> BinaryPatches.patched(field, 4 + index * 8, 8, value) }
        if (declaredSize == 4 || declaredSize == 28) BinaryPatches.patched(field, field.length - 4, 4, 9)
        field
    }

    static byte[] joined(byte[]... parts) {
        def output = new ByteArrayOutputStream()
        parts.each { output.write(it) }
        output.toByteArray()
    }

    static byte[] unrelated() {
        [0x55, 0x54, 4, 0, 0, 0, 0, 0] as byte[]
    }
}
