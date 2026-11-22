package org.libprunus.file.fixture

final class BinaryPatches {
    static byte[] patched(byte[] bytes, int offset, int width, long value) {
        for (int index = 0; index < width; index++) bytes[offset + index] = (byte) (value >> (8 * index))
        bytes
    }

    static byte[] patchedAll(byte[] bytes, List<List<Number>> patches) {
        patches.each { offset, width, value -> patched(bytes, (int) offset, (int) width, (long) value) }
        bytes
    }

    static byte[] resized(byte[] bytes, int delta) {
        Arrays.copyOf(bytes, bytes.length + delta)
    }
}
