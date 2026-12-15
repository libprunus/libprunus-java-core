package org.libprunus.file

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficeFileFixtures
import org.libprunus.file.fixture.OpenedInputs
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class OfficeEncryptionIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES
    private static final int WORK_MEMBER_LIMIT = 100
    private static final long PREFIX_BYTES = 8
    private static final long CONTIGUOUS_MINI_BYTES_AFTER_PREFIX = 16576L
    private static final long SCATTERED_MINI_BYTES_AFTER_PREFIX = 18496L
    private static final long DIFAT_BYTES_AFTER_PREFIX = 2176L
    private static final long HEADER_ONLY_BYTES_AFTER_PREFIX = 512L

    @TempDir Path directory

    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    def 'valid root encrypted package streams are classified for every Office kind and CFB sector version'() {
        given:
        byte[] original = OfficeFileFixtures.compound(version, miniature, protection)
        Path file = directory.resolve('sample-encrypted.bin')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(version == 3 ? 4 : 32).build()
        def detector = new OfficeFileDetector(kind)
        long signatureBytes = PREFIX_BYTES
        int sectorSize = version == 3 ? 512 : 4096
        int sectorsRead = miniature ? 4 : 3
        int entryBytesRead = miniature ? 128 : 64
        long physicalBytesRead = signatureBytes + sectorsRead * sectorSize + entryBytesRead

        when:
        def result = FileContentInspection.inspect(detector, file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.ENCRYPTED
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            budget.remainingPhysicalBytes() == PASSES * original.length - physicalBytesRead
            budget.remainingPhysicalBytes() > (PASSES - 3) * original.length
            Files.readAllBytes(file) == original
        }

        where:
        [version, miniature, protection, kind] << [[3, 4], [true, false],
                OfficeFileFixtures.Protection.values().toList(), OfficeFileDetector.Kind.values().toList()].combinations()
    }

    def 'a reachable encrypted package marker does not excuse an orphan live stream'() {
        given:
        byte[] original = OfficeFileFixtures.compound()
        OfficeFileFixtures.entry(original, 1024 + 256, 'UnlinkedEntry', 2, OfficeFileFixtures.END, 0)
        Path file = directory.resolve('sample-unlinked.bin')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(4).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == original
        }
    }

    def 'the root directory color does not alter encrypted package reachability'() {
        given:
        byte[] original = OfficeFileFixtures.compound()
        original[1024 + 67] = 0
        Path file = directory.resolve('sample-root.bin')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.ENCRYPTED
            Files.readAllBytes(file) == original
        }
    }

    def 'version four mini sector lookups use bounded small pages for contiguous and scattered chains'() {
        given:
        byte[] original = OfficeFileFixtures.miniCompound(layout)
        Path file = directory.resolve('sample-mini.bin')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.ENCRYPTED
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            budget.remainingPhysicalBytes() == PASSES * original.length - expectedPhysical
            budget.remainingPhysicalBytes() > (PASSES - 3) * original.length
            Files.readAllBytes(file) == original
        }

        where:
        layout                                         || expectedPhysical
        OfficeFileFixtures.MiniLayout.CONTIGUOUS        || PREFIX_BYTES + CONTIGUOUS_MINI_BYTES_AFTER_PREFIX
        OfficeFileFixtures.MiniLayout.SCATTERED          || PREFIX_BYTES + SCATTERED_MINI_BYTES_AFTER_PREFIX
    }

    enum Damage {
        MAGIC_ONLY, IDLE_MARKER, NESTED_MARKER, STORAGE_MARKER, DUPLICATE_MARKER,
        BAD_UTF16, MISSING_TERMINATOR, BAD_NAME_LENGTH, BAD_VERSION, BAD_BYTE_ORDER,
        BAD_SECTOR_SHIFT, BAD_MINI_SHIFT, BAD_CUTOFF, TOO_MANY_FAT_SECTORS,
        OUTSIDE_DIRECTORY, BAD_DIRECTORY_POINTER, ROOT_AS_CHILD, DIRECTORY_CYCLE,
        MINI_CYCLE, MINI_ALIAS, SHORT_MINI_CHAIN, BIG_DECLARED_SIZE, NEGATIVE_SIZE,
        TRUNCATED_SECTOR, FAT_ALIAS, OUTSIDE_MINI_SECTOR, BAD_LATER_STREAM,
        BIG_STREAM_CYCLE, BIG_STREAM_SHORT, BIG_STREAM_ALIAS, DIFAT_CYCLE,
        DIFAT_ALIAS, BAD_DIFAT_MARKER, BAD_HEADER_PADDING, V4_DIRECTORY_COUNT, OVERFLOW_DECLARED_SIZE, UNUSED_MINI_FAT_LINK,
        DIRECTORY_NODE_CYCLE, DIRECTORY_NODE_ALIAS, V4_DIRECTORY_CYCLE,
        DIFAT_SHORT_DECLARED_CYCLE, BIG_TAIL_CYCLE, ROOT_MINI_STREAM_CYCLE, MINI_FAT_CHAIN_CYCLE
    }

    def 'CFB structural aliases mismatch while reachable allocation and directory cycles are too complex'() {
        given:
        byte[] original = damaged(damage)
        Path file = directory.resolve('sample-damaged.bin')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().build()
        def expected = switch (damage) {
            case Damage.DIRECTORY_CYCLE, Damage.MINI_CYCLE, Damage.BIG_STREAM_CYCLE,
                    Damage.DIFAT_CYCLE, Damage.DIRECTORY_NODE_CYCLE, Damage.V4_DIRECTORY_CYCLE,
                    Damage.DIFAT_SHORT_DECLARED_CYCLE, Damage.BIG_TAIL_CYCLE,
                    Damage.ROOT_MINI_STREAM_CYCLE, Damage.MINI_FAT_CHAIN_CYCLE -> FileInspectionResult.TOO_COMPLEX
            case Damage.MAGIC_ONLY, Damage.IDLE_MARKER, Damage.NESTED_MARKER, Damage.STORAGE_MARKER,
                    Damage.DUPLICATE_MARKER, Damage.BAD_UTF16, Damage.MISSING_TERMINATOR,
                    Damage.BAD_NAME_LENGTH, Damage.BAD_VERSION, Damage.BAD_BYTE_ORDER,
                    Damage.BAD_SECTOR_SHIFT, Damage.BAD_MINI_SHIFT, Damage.BAD_CUTOFF,
                    Damage.TOO_MANY_FAT_SECTORS, Damage.OUTSIDE_DIRECTORY, Damage.BAD_DIRECTORY_POINTER,
                    Damage.ROOT_AS_CHILD, Damage.MINI_ALIAS, Damage.SHORT_MINI_CHAIN, Damage.BIG_DECLARED_SIZE,
                    Damage.NEGATIVE_SIZE, Damage.TRUNCATED_SECTOR, Damage.FAT_ALIAS,
                    Damage.OUTSIDE_MINI_SECTOR, Damage.BAD_LATER_STREAM, Damage.BIG_STREAM_SHORT,
                    Damage.BIG_STREAM_ALIAS, Damage.DIFAT_ALIAS, Damage.BAD_DIFAT_MARKER,
                    Damage.BAD_HEADER_PADDING, Damage.V4_DIRECTORY_COUNT, Damage.OVERFLOW_DECLARED_SIZE,
                    Damage.UNUSED_MINI_FAT_LINK, Damage.DIRECTORY_NODE_ALIAS -> FileInspectionResult.MISMATCH
        }

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == expected
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(file) == original
        }

        where:
        damage << Damage.values()
    }

    def 'nested and storage markers are structurally valid CFB directories without an encrypted root stream'() {
        given:
        byte[] original = damaged(damage)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(4).build()
        def compound = OpenedCompoundFile.open(opened, directory, original, budget)

        when:
        boolean encrypted = compound.encrypted()

        then:
        verifyAll {
            !encrypted
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            Files.readAllBytes(compound.file) == original
        }

        where:
        damage << [Damage.NESTED_MARKER, Damage.STORAGE_MARKER]
    }

    def 'extended DIFAT and noncontiguous FAT chains remain valid containers'() {
        given:
        byte[] original = extended ? OfficeFileFixtures.extendedCompound() : OfficeFileFixtures.nonContiguousCompound()
        Path file = directory.resolve('sample-chains.bin')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(4).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.ENCRYPTED
            Files.readAllBytes(file) == original
        }

        where:
        extended << [true, false]
    }

    def 'CFB metadata inspection does not spend the expansion budget even when that budget is small'() {
        given:
        Path file = directory.resolve('sample-small-budget.bin')
        byte[] original = OfficeFileFixtures.compound()
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(limit).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.ENCRYPTED
            budget.remainingExpandedBytes() == limit
            budget.remainingPhysicalBytes() == PASSES * original.length - (PREFIX_BYTES + DIFAT_BYTES_AFTER_PREFIX)
            budget.remainingPhysicalBytes() > (PASSES - 3) * original.length
            Files.readAllBytes(file) == original
        }

        where:
        limit << [1L, 4L, 512L, 516L, 700L]
    }

    def 'directory slots count as members, so the exact slot count is accepted, one fewer is refused and no container stays open'() {
        given:
        Path file = directory.resolve('sample-directory.bin')
        Files.write(file, OfficeFileFixtures.compound(version))
        def budget = new FileInspectionBudgetBuilder().maximumMembers(memberLimit).maximumDepth(1).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == expected
            budget.depth == 0
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
        }

        where:
        version | memberLimit || expected
        3       | 3           || FileInspectionResult.TOO_MANY_MEMBERS
        3       | 4           || FileInspectionResult.ENCRYPTED
        4       | 31          || FileInspectionResult.TOO_MANY_MEMBERS
        4       | 32          || FileInspectionResult.ENCRYPTED
    }

    def 'CFB traversal work exhaustion cannot classify a marker or retain an open container'() {
        given:
        Path file = directory.resolve('sample-work.bin')
        byte[] original = OfficeFileFixtures.compound()
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(WORK_MEMBER_LIMIT).maximumDepth(1).build()
        budget.prepareFile(original.length)
        long maximumWork = original.length * PASSES + WORK_MEMBER_LIMIT
        (maximumWork - 2).times { budget.consumeWork() }

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.TOO_COMPLEX
            budget.work == maximumWork
            budget.remainingPhysicalBytes() == PASSES * original.length - (PREFIX_BYTES + HEADER_ONLY_BYTES_AFTER_PREFIX)
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            budget.depth == 0
        }
    }

    def 'cached FAT lookups avoid physical reads while still consuming one node per lookup'() {
        given:
        def budget = new FileInspectionBudgetBuilder().build()
        def sectors = OpenedCompoundFile.open(opened, directory, OfficeFileFixtures.compound(), budget).sectors
        sectors.next(1)
        long remainingBefore = budget.remainingPhysicalBytes()
        long workBefore = budget.work

        when:
        int result = sectors.next(1)

        then:
        verifyAll {
            result == -2
            budget.remainingPhysicalBytes() == remainingBefore
            budget.work == workBefore + 1
        }
    }

    private static byte[] damaged(Damage damage) {
        byte[] bytes = switch (damage) {
            case Damage.BIG_STREAM_CYCLE, Damage.BIG_STREAM_SHORT, Damage.BIG_STREAM_ALIAS, Damage.BIG_TAIL_CYCLE -> OfficeFileFixtures.compound(3, false, OfficeFileFixtures.Protection.PASSWORD)
            case Damage.DIFAT_CYCLE, Damage.DIFAT_ALIAS, Damage.BAD_DIFAT_MARKER, Damage.DIFAT_SHORT_DECLARED_CYCLE -> OfficeFileFixtures.extendedCompound()
            case Damage.BAD_HEADER_PADDING, Damage.V4_DIRECTORY_COUNT, Damage.OVERFLOW_DECLARED_SIZE, Damage.V4_DIRECTORY_CYCLE -> OfficeFileFixtures.compound(4, true)
            default -> OfficeFileFixtures.compound(3, true, OfficeFileFixtures.Protection.PASSWORD)
        }
        int directory = 1024
        int marker = directory + 128
        switch (damage) {
            case Damage.MAGIC_ONLY -> { bytes = Arrays.copyOf(bytes, 8) }
            case Damage.IDLE_MARKER -> {
                bytes[marker + 66] = 0
                OfficeFileFixtures.putLittleEndianInt(bytes, directory + 76, 2)
            }
            case Damage.NESTED_MARKER -> {
                OfficeFileFixtures.entry(bytes, marker, 'Cabinet', 1, 0, 0)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 76, 2)
                OfficeFileFixtures.entry(bytes, directory + 256, 'EncryptedPackage', 2, 0, 32)
            }
            case Damage.STORAGE_MARKER -> {
                OfficeFileFixtures.entry(bytes, marker, 'EncryptedPackage', 1, 0, 0)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 68, 2)
            }
            case Damage.DUPLICATE_MARKER -> {
                OfficeFileFixtures.entry(bytes, directory + 256, 'encryptedpackage', 2, -2, 0)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 68, -1)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 72, 2)
            }
            case Damage.BAD_UTF16 -> { bytes[marker] = 0; bytes[marker + 1] = (byte) 0xd8 }
            case Damage.MISSING_TERMINATOR -> { bytes[marker + 32] = 1 }
            case Damage.BAD_NAME_LENGTH -> { bytes[marker + 64] = 65 }
            case Damage.BAD_VERSION -> { bytes[26] = 5 }
            case Damage.BAD_BYTE_ORDER -> { bytes[28] = 0 }
            case Damage.BAD_SECTOR_SHIFT -> { bytes[30] = 12 }
            case Damage.BAD_MINI_SHIFT -> { bytes[32] = 9 }
            case Damage.BAD_CUTOFF -> { OfficeFileFixtures.putLittleEndianInt(bytes, 56, 2048) }
            case Damage.TOO_MANY_FAT_SECTORS -> { OfficeFileFixtures.putLittleEndianInt(bytes, 44, Integer.MAX_VALUE) }
            case Damage.OUTSIDE_DIRECTORY -> { OfficeFileFixtures.putLittleEndianInt(bytes, 48, 400) }
            case Damage.BAD_DIRECTORY_POINTER -> { OfficeFileFixtures.putLittleEndianInt(bytes, marker + 72, 400) }
            case Damage.ROOT_AS_CHILD -> { OfficeFileFixtures.putLittleEndianInt(bytes, directory + 76, 0) }
            case Damage.DIRECTORY_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 4, 1) }
            case Damage.MINI_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 1536, 0) }
            case Damage.MINI_ALIAS -> {
                OfficeFileFixtures.putLittleEndianInt(bytes, directory + 256 + 116, 0)
                OfficeFileFixtures.putLittleEndianInt(bytes, directory + 256 + 120, 16)
            }
            case Damage.SHORT_MINI_CHAIN -> { OfficeFileFixtures.putLittleEndianInt(bytes, marker + 120, 128) }
            case Damage.BIG_DECLARED_SIZE -> { OfficeFileFixtures.putLittleEndianInt(bytes, marker + 120, Integer.MAX_VALUE) }
            case Damage.NEGATIVE_SIZE -> { OfficeFileFixtures.putLittleEndianInt(bytes, marker + 124, Integer.MIN_VALUE) }
            case Damage.TRUNCATED_SECTOR -> { bytes = Arrays.copyOf(bytes, bytes.length - 1) }
            case Damage.FAT_ALIAS -> { OfficeFileFixtures.putLittleEndianInt(bytes, directory + 116, 0) }
            case Damage.OUTSIDE_MINI_SECTOR -> { OfficeFileFixtures.putLittleEndianInt(bytes, marker + 116, 17) }
            case Damage.BAD_LATER_STREAM -> { OfficeFileFixtures.putLittleEndianInt(bytes, directory + 256 + 116, 123) }
            case Damage.BIG_STREAM_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 2 * 4, 2) }
            case Damage.BIG_STREAM_SHORT -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 2 * 4, -2) }
            case Damage.BIG_STREAM_ALIAS -> {
                OfficeFileFixtures.putLittleEndianInt(bytes, directory + 256 + 116, 2)
                OfficeFileFixtures.putLittleEndianInt(bytes, directory + 256 + 120, 4096)
            }
            case Damage.DIFAT_CYCLE -> {
                OfficeFileFixtures.putLittleEndianInt(bytes, 72, 2)
                OfficeFileFixtures.putLittleEndianInt(bytes, 111 * 512 + 127 * 4, 110)
            }
            case Damage.DIFAT_ALIAS -> { OfficeFileFixtures.putLittleEndianInt(bytes, 76, 110) }
            case Damage.BAD_DIFAT_MARKER -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 110 * 4, -2) }
            case Damage.BAD_HEADER_PADDING -> { bytes[512] = 1 }
            case Damage.V4_DIRECTORY_COUNT -> { OfficeFileFixtures.putLittleEndianInt(bytes, 40, 0) }
            case Damage.OVERFLOW_DECLARED_SIZE -> {
                OfficeFileFixtures.putLittleEndianInt(bytes, 8192 + 128 + 120, -1)
                OfficeFileFixtures.putLittleEndianInt(bytes, 8192 + 128 + 124, Integer.MAX_VALUE)
            }
            case Damage.UNUSED_MINI_FAT_LINK -> { OfficeFileFixtures.putLittleEndianInt(bytes, 1536 + 4, 500) }
            case Damage.DIRECTORY_NODE_CYCLE -> {
                OfficeFileFixtures.entry(bytes, marker, 'Cabinet', 1, 0, 0)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 76, 1)
            }
            case Damage.DIRECTORY_NODE_ALIAS -> {
                OfficeFileFixtures.entry(bytes, marker, 'Cabinet', 1, 0, 0)
                OfficeFileFixtures.entry(bytes, directory + 256, 'EncryptedPackage', 2, 0, 32)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 72, 2)
                OfficeFileFixtures.putLittleEndianInt(bytes, marker + 76, 2)
            }
            case Damage.V4_DIRECTORY_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 4096 + 4, 1) }
            case Damage.DIFAT_SHORT_DECLARED_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 111 * 512 + 127 * 4, 110) }
            case Damage.BIG_TAIL_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 9 * 4, 2) }
            case Damage.ROOT_MINI_STREAM_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 3 * 4, 3) }
            case Damage.MINI_FAT_CHAIN_CYCLE -> { OfficeFileFixtures.putLittleEndianInt(bytes, 512 + 2 * 4, 2) }
        }
        bytes
    }
}
