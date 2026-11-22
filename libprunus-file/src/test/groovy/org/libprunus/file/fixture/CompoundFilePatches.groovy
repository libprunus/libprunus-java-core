package org.libprunus.file.fixture

final class CompoundFilePatches {
    static final int SECTOR_SIZE = 512
    static final int ENTRY_SIZE = 128
    static final int FAT_OFFSET = 512
    static final int DIRECTORY_OFFSET = 1024
    static final int MINI_FAT_OFFSET = 1536
    static final int KIND_FIELD = 66
    static final int COLOR_FIELD = 67
    static final int LEFT_FIELD = 68
    static final int RIGHT_FIELD = 72
    static final int CHILD_FIELD = 76
    static final int START_FIELD = 116
    static final int SIZE_FIELD = 120

    static byte[] fatEntry(byte[] bytes, int index, int value) {
        BinaryPatches.patched(bytes, FAT_OFFSET + index * 4, 4, value)
    }

    static byte[] miniFatEntry(byte[] bytes, int index, int value) {
        BinaryPatches.patched(bytes, MINI_FAT_OFFSET + index * 4, 4, value)
    }

    static byte[] directoryField(byte[] bytes, int entryIndex, int field, int width, long value) {
        BinaryPatches.patched(bytes, DIRECTORY_OFFSET + entryIndex * ENTRY_SIZE + field, width, value)
    }

    static byte[] directoryEntry(byte[] bytes, int entryIndex, String name, int kind, int start, long size) {
        OfficeFileFixtures.entry(bytes, DIRECTORY_OFFSET + entryIndex * ENTRY_SIZE, name, kind, start, size)
        bytes
    }

    static byte[] difatSector(byte[] bytes, int sector, int next) {
        int offset = (sector + 1) * SECTOR_SIZE
        for (int index = 0; index < SECTOR_SIZE / 4 - 1; index++) BinaryPatches.patched(bytes, offset + index * 4, 4, -1)
        BinaryPatches.patched(bytes, offset + SECTOR_SIZE - 4, 4, next)
    }
}
