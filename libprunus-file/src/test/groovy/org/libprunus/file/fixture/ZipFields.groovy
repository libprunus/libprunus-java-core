package org.libprunus.file.fixture

final class ZipFields {
    private static final Map<String, List<Integer>> LOCAL = [
        signature: [0, 4], flags: [6, 2], method: [8, 2], crc: [14, 4], compressed: [18, 4], size: [22, 4],
        nameLength: [26, 2], extraLength: [28, 2]]
    private static final Map<String, List<Integer>> CENTRAL = [
        signature: [0, 4], flags: [8, 2], method: [10, 2], crc: [16, 4], compressed: [20, 4], size: [24, 4],
        nameLength: [28, 2], extraLength: [30, 2], commentLength: [32, 2], disk: [34, 2], localOffset: [42, 4]]
    private static final Map<String, List<Integer>> END = [
        signature: [0, 4], disk: [4, 2], directoryDisk: [6, 2], diskMembers: [8, 2], members: [10, 2],
        size: [12, 4], start: [16, 4], commentLength: [20, 2]]
    private static final Map<String, List<Integer>> LOCATOR = [
        signature: [0, 4], disk: [4, 4], record: [8, 8], disks: [16, 4]]
    private static final Map<String, List<Integer>> EXTENDED = [
        signature: [0, 4], length: [4, 8], disk: [16, 4], directoryDisk: [20, 4], diskMembers: [24, 8],
        members: [32, 8], size: [40, 8], start: [48, 8]]

    static byte[] patched(ZipImages.Image image, String scope, String field, long value, int entry = 0) {
        long base
        List<Integer> spec
        switch (scope) {
            case 'local': base = image.entries[entry].localOffset; spec = LOCAL[field]; break
            case 'central': base = image.entries[entry].centralOffset; spec = CENTRAL[field]; break
            case 'end': base = image.endRecord; spec = END[field]; break
            case 'locator': base = image.endRecord - 20; spec = LOCATOR[field]; break
            case 'extended': base = image.zip64Record; spec = EXTENDED[field]; break
            case 'descriptor': base = image.entries[entry].descriptorOffset; spec = [(int) value >>> 32, 0]; break
            default: throw new IllegalArgumentException(scope)
        }
        assert spec != null: "${scope}.${field}"
        ZipImages.patch(image.bytes, base + spec[0], spec[1], value)
    }

    static ZipImages.Image applied(ZipImages.Image image, String scope, String field, long value, int entry = 0) {
        new ZipImages.Image(entries: image.entries, bytes: patched(image, scope, field, value, entry),
                directoryStart: image.directoryStart, directoryEnd: image.directoryEnd,
                endRecord: image.endRecord, zip64Record: image.zip64Record)
    }

    static byte[] patchedAt(ZipImages.Image image, long offset, int width, long value) {
        ZipImages.patch(image.bytes, offset, width, value)
    }
}
