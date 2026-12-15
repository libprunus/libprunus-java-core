package org.libprunus.file.fixture

final class CompoundPackages {
    private static final int SECTOR_SIZE = 512
    private static final int DIRECTORY_OFFSET = 2 * SECTOR_SIZE
    private static final int ENTRY_SIZE = 128
    private static final int FIRST_ENTRY_OFFSET = DIRECTORY_OFFSET + ENTRY_SIZE
    private static final int SECOND_ENTRY_OFFSET = FIRST_ENTRY_OFFSET + ENTRY_SIZE
    private static final int LEFT_SIBLING_FIELD = 68
    private static final int RIGHT_SIBLING_FIELD = 72
    private static final int SECOND_ENTRY_INDEX = 2
    private static final int STREAM = 2
    private static final int STREAM_SIZE = 32
    private static final int END_OF_CHAIN = -2
    private static final int NO_SIBLING = -1
    private static final String ENCRYPTED_PACKAGE = 'EncryptedPackage'

    static byte[] withoutEncryptedPackage() {
        byte[] bytes = OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD)
        OfficeFileFixtures.entry(bytes, FIRST_ENTRY_OFFSET, 'WordDocument', STREAM, 0, STREAM_SIZE)
        bytes
    }

    static byte[] withTwoEncryptedPackages() {
        byte[] bytes = OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD)
        OfficeFileFixtures.entry(bytes, SECOND_ENTRY_OFFSET, ENCRYPTED_PACKAGE, STREAM, END_OF_CHAIN, 0)
        OfficeFileFixtures.putLittleEndianInt(bytes, FIRST_ENTRY_OFFSET + LEFT_SIBLING_FIELD, NO_SIBLING)
        OfficeFileFixtures.putLittleEndianInt(bytes, FIRST_ENTRY_OFFSET + RIGHT_SIBLING_FIELD, SECOND_ENTRY_INDEX)
        bytes
    }
}
