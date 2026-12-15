package org.libprunus.crypto.zip

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.crypto.zip.fixture.JdkOracles.hex
import static org.libprunus.crypto.zip.fixture.ZipRaw.*
import static org.libprunus.crypto.zip.fixture.ZipTestValues.MODIFIED
import static org.libprunus.crypto.zip.fixture.ZipTestValues.PASSWORD

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import spock.lang.Specification

class ZipRecordsSpec extends Specification {
    private static final int NTFS_TIME_ID = 0x000a

    // Offsets follow APPNOTE 4.3.12 (central header), 4.3.14 (ZIP64 end record), 4.3.15 (locator) and 4.3.16 (end record).
    private static final int CENTRAL_SIGNATURE = 0x02014b50
    private static final int ZIP64_END_SIGNATURE = 0x06064b50
    private static final int CENTRAL_FIXED_BYTES = 46
    private static final int CENTRAL_CRC_OFFSET = 16
    private static final int CENTRAL_COMPRESSED_OFFSET = 20
    private static final int CENTRAL_UNCOMPRESSED_OFFSET = 24
    private static final int CENTRAL_NAME_LENGTH_OFFSET = 28
    private static final int CENTRAL_EXTRA_LENGTH_OFFSET = 30
    private static final int CENTRAL_HEADER_OFFSET_OFFSET = 42
    private static final int EXTRA_HEADER_BYTES = 4
    private static final int ZIP64_FIELD_BYTES = 8
    private static final int ZIP64_END_BYTES = 56
    private static final int ZIP64_END_REMAINING_BYTES = 44
    private static final int ZIP64_VERSION = 45
    private static final int ZIP64_TAIL_BYTES = ZIP64_END_BYTES + ZIP64_LOCATOR_SIZE + CLASSIC_END_SIZE
    private static final int ENTRY_COUNT_OFFSET = 10
    private static final int END_SIZE_OFFSET = 12
    private static final int END_OFFSET_OFFSET = 16

    private static final long CLASSIC_LIMIT = 0xFFFFFFFEL
    private static final long ZIP64_THRESHOLD = 0xFFFFFFFFL
    private static final long ALL_ONES = 0xFFFFFFFFL
    private static final long CRC = 0xCAFEBABEL
    private static final long ORIGINAL_SMALL = 100L
    private static final long COMPRESSED_SMALL = 200L
    private static final long OFFSET_SMALL = 300L
    private static final long ORIGINAL_LARGE = 0x100000005L
    private static final long COMPRESSED_LARGE = 0x200000007L
    private static final long OFFSET_LARGE = 0x300000009L
    private static final int LARGEST_CLASSIC_COUNT = 0xFFFE
    private static final int SMALLEST_ZIP64_COUNT = 0xFFFF
    private static final int HUGE_COUNT = 70_000
    private static final long ARBITRARY_POSITION = 50L

    private static final byte[] NAME = "entry.txt".getBytes(UTF_8)

    private final List<AesEntryEncryption> encryptions = []

    def cleanup() {
        encryptions*.close()
    }

    private CentralEntry centralEntry(long original, long compressed, long offset) {
        def encryption = AesEntryEncryption.start(PASSWORD.toCharArray(), new SecureRandom())
        encryptions << encryption
        CentralEntry.builder(NAME, DosTime.of(MODIFIED))
                .encryption(encryption)
                .crc(CRC)
                .uncompressedSize(original)
                .compressedSize(compressed)
                .headerOffset(offset)
                .build()
    }

    private static Map<String, Object> centralHeader(byte[] bytes, int start = 0) {
        def buffer = littleEndian(bytes)
        int extraStart = start + CENTRAL_FIXED_BYTES + unsigned16(buffer, start + CENTRAL_NAME_LENGTH_OFFSET)
        int extraLength = unsigned16(buffer, start + CENTRAL_EXTRA_LENGTH_OFFSET)
        def extras = []
        def zip64Data = new byte[0]
        int cursor = extraStart
        while (cursor < extraStart + extraLength) {
            int size = unsigned16(buffer, cursor + 2)
            def data = Arrays.copyOfRange(bytes, cursor + EXTRA_HEADER_BYTES, cursor + EXTRA_HEADER_BYTES + size)
            int id = unsigned16(buffer, cursor)
            extras << [id: id, data: data]
            if (id == ZIP64_EXTRA_ID) {
                zip64Data = data
            }
            cursor += EXTRA_HEADER_BYTES + size
        }
        [
            signature       : buffer.getInt(start),
            crc             : unsigned32(buffer, start + CENTRAL_CRC_OFFSET),
            compressedSize  : unsigned32(buffer, start + CENTRAL_COMPRESSED_OFFSET),
            uncompressedSize: unsigned32(buffer, start + CENTRAL_UNCOMPRESSED_OFFSET),
            headerOffset    : unsigned32(buffer, start + CENTRAL_HEADER_OFFSET_OFFSET),
            extraLength     : extraLength,
            extras          : extras,
            zip64Data       : zip64Data,
            end             : extraStart + extraLength
        ]
    }

    private static Map<String, Object> classicEnd(byte[] bytes, int start) {
        def buffer = littleEndian(bytes)
        [
            signature: buffer.getInt(start),
            entries  : unsigned16(buffer, start + ENTRY_COUNT_OFFSET),
            size     : unsigned32(buffer, start + END_SIZE_OFFSET),
            offset   : unsigned32(buffer, start + END_OFFSET_OFFSET)
        ]
    }

    private static Map<String, Object> zip64Tail(byte[] bytes, int start) {
        ByteBuffer buffer = littleEndian(bytes)
        int locator = start + ZIP64_END_BYTES
        [
            signature        : buffer.getInt(start),
            remainingBytes   : buffer.getLong(start + 4),
            versionMade      : unsigned16(buffer, start + 12),
            versionNeeded    : unsigned16(buffer, start + 14),
            disk             : buffer.getInt(start + 16),
            directoryDisk    : buffer.getInt(start + 20),
            entriesOnDisk    : buffer.getLong(start + 24),
            entries          : buffer.getLong(start + 32),
            size             : buffer.getLong(start + 40),
            offset           : buffer.getLong(start + 48),
            locatorSignature : buffer.getInt(locator),
            locatorDisk      : buffer.getInt(locator + 4),
            zip64RecordOffset: buffer.getLong(locator + 8),
            locatorDisks     : buffer.getInt(locator + 16),
            classic          : classicEnd(bytes, start + ZIP64_END_BYTES + ZIP64_LOCATOR_SIZE)
        ]
    }

    private static long classic(long value, List<Long> zip64Values) {
        zip64Values.contains(value) ? ALL_ONES : value
    }

    private static byte[] zip64DataOf(List<Long> zip64Values) {
        def buffer = ByteBuffer.allocate(ZIP64_FIELD_BYTES * zip64Values.size()).order(ByteOrder.LITTLE_ENDIAN)
        zip64Values.each { buffer.putLong(it) }
        buffer.array()
    }

    def "writeDataDescriptor of original #original and compressed #compressed writes the signature, the CRC and both sizes as 8 bytes"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        def entry = centralEntry(original, compressed, OFFSET_SMALL)

        when:
        records.writeDataDescriptor(entry)

        then:
        def bytes = output.toByteArray()
        def buffer = littleEndian(bytes)
        verifyAll {
            bytes.length == DESCRIPTOR_SIZE
            buffer.getInt(0) == DESCRIPTOR_SIGNATURE
            unsigned32(buffer, 4) == CRC
            buffer.getLong(8) == compressed
            buffer.getLong(16) == original
            records.position() == bytes.length
        }

        where:
        original       | compressed
        ORIGINAL_SMALL | COMPRESSED_SMALL
        ORIGINAL_LARGE | COMPRESSED_LARGE
    }

    def "writeCentralDirectory of original #original, compressed #compressed and offset #offset puts exactly #zip64Values in the ZIP64 extra and all-ones in the classic fields"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        def entry = centralEntry(original, compressed, offset)
        def ownExtra = Arrays.copyOfRange(entry.extraField(), EXTRA_HEADER_BYTES, entry.extraField().length)
        def expectedZip64Data = zip64DataOf(zip64Values)
        def expectedIds = zip64Values.isEmpty() ? [AES_EXTRA_ID, NTFS_TIME_ID] : [ZIP64_EXTRA_ID, AES_EXTRA_ID, NTFS_TIME_ID]

        when:
        records.writeCentralDirectory([entry])

        then:
        def header = centralHeader(output.toByteArray())
        verifyAll {
            header.signature == CENTRAL_SIGNATURE
            header.crc == CRC
            header.uncompressedSize == classic(original, zip64Values)
            header.compressedSize == classic(compressed, zip64Values)
            header.headerOffset == classic(offset, zip64Values)
            header.extras*.id == expectedIds
            header.extraLength == header.extras.sum { EXTRA_HEADER_BYTES + it.data.length }
            Arrays.equals(header.extras.find { it.id == AES_EXTRA_ID }.data, ownExtra)
            hex(header.zip64Data) == hex(expectedZip64Data)
        }

        where:
        original        | compressed       | offset          || zip64Values
        ORIGINAL_SMALL  | COMPRESSED_SMALL | OFFSET_SMALL    || []
        ORIGINAL_LARGE  | COMPRESSED_SMALL | OFFSET_SMALL    || [ORIGINAL_LARGE]
        ORIGINAL_SMALL  | COMPRESSED_LARGE | OFFSET_SMALL    || [COMPRESSED_LARGE]
        ORIGINAL_SMALL  | COMPRESSED_SMALL | OFFSET_LARGE    || [OFFSET_LARGE]
        ORIGINAL_LARGE  | COMPRESSED_LARGE | OFFSET_SMALL    || [ORIGINAL_LARGE, COMPRESSED_LARGE]
        ORIGINAL_LARGE  | COMPRESSED_SMALL | OFFSET_LARGE    || [ORIGINAL_LARGE, OFFSET_LARGE]
        ORIGINAL_SMALL  | COMPRESSED_LARGE | OFFSET_LARGE    || [COMPRESSED_LARGE, OFFSET_LARGE]
        ORIGINAL_LARGE  | COMPRESSED_LARGE | OFFSET_LARGE    || [ORIGINAL_LARGE, COMPRESSED_LARGE, OFFSET_LARGE]
        CLASSIC_LIMIT   | COMPRESSED_SMALL | OFFSET_SMALL    || []
        ZIP64_THRESHOLD | COMPRESSED_SMALL | OFFSET_SMALL    || [ZIP64_THRESHOLD]
        ORIGINAL_SMALL  | CLASSIC_LIMIT    | OFFSET_SMALL    || []
        ORIGINAL_SMALL  | ZIP64_THRESHOLD  | OFFSET_SMALL    || [ZIP64_THRESHOLD]
        ORIGINAL_SMALL  | COMPRESSED_SMALL | CLASSIC_LIMIT   || []
        ORIGINAL_SMALL  | COMPRESSED_SMALL | ZIP64_THRESHOLD || [ZIP64_THRESHOLD]
    }

    def "writeCentralDirectory of two entries gives only the overflowing second entry a ZIP64 extra"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        def first = centralEntry(ORIGINAL_SMALL, COMPRESSED_SMALL, OFFSET_SMALL)
        def second = centralEntry(ORIGINAL_LARGE, COMPRESSED_LARGE, OFFSET_LARGE)
        def expectedSecondZip64Data = zip64DataOf([ORIGINAL_LARGE, COMPRESSED_LARGE, OFFSET_LARGE])

        when:
        records.writeCentralDirectory([first, second])

        then:
        def bytes = output.toByteArray()
        def firstHeader = centralHeader(bytes)
        def secondHeader = centralHeader(bytes, firstHeader.end)
        def end = classicEnd(bytes, bytes.length - CLASSIC_END_SIZE)
        verifyAll {
            firstHeader.extras*.id == [AES_EXTRA_ID, NTFS_TIME_ID]
            firstHeader.uncompressedSize == ORIGINAL_SMALL
            firstHeader.compressedSize == COMPRESSED_SMALL
            firstHeader.headerOffset == OFFSET_SMALL
            secondHeader.signature == CENTRAL_SIGNATURE
            secondHeader.extras*.id == [ZIP64_EXTRA_ID, AES_EXTRA_ID, NTFS_TIME_ID]
            secondHeader.uncompressedSize == ALL_ONES
            secondHeader.compressedSize == ALL_ONES
            secondHeader.headerOffset == ALL_ONES
            hex(secondHeader.zip64Data) == hex(expectedSecondZip64Data)
            end.entries == 2
            end.size == secondHeader.end
            end.offset == 0
        }
    }

    def "writeCentralDirectory starting at the largest classic position writes only the classic end record"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        records.@position = CLASSIC_LIMIT
        def entry = centralEntry(ORIGINAL_SMALL, COMPRESSED_SMALL, OFFSET_SMALL)

        when:
        records.writeCentralDirectory([entry])

        then:
        def bytes = output.toByteArray()
        def header = centralHeader(bytes)
        def end = classicEnd(bytes, header.end)
        verifyAll {
            bytes.length == header.end + CLASSIC_END_SIZE
            end.signature == END_SIGNATURE
            end.entries == 1
            end.size == header.end
            end.offset == CLASSIC_LIMIT
            records.position() == CLASSIC_LIMIT + bytes.length
        }
    }

    def "writeCentralDirectory starting at the first ZIP64 position writes the ZIP64 records with the exact offset and size"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        records.@position = ZIP64_THRESHOLD
        def entry = centralEntry(ORIGINAL_SMALL, COMPRESSED_SMALL, OFFSET_SMALL)

        when:
        records.writeCentralDirectory([entry])

        then:
        def bytes = output.toByteArray()
        def header = centralHeader(bytes)
        def tail = zip64Tail(bytes, header.end)
        verifyAll {
            bytes.length == header.end + ZIP64_TAIL_BYTES
            tail.signature == ZIP64_END_SIGNATURE
            tail.entries == 1
            tail.size == header.end
            tail.offset == ZIP64_THRESHOLD
            tail.zip64RecordOffset == ZIP64_THRESHOLD + header.end
            tail.classic.entries == 1
            tail.classic.size == header.end
            tail.classic.offset == ALL_ONES
            records.position() == ZIP64_THRESHOLD + bytes.length
        }
    }

    def "writeEndRecords of #count entries with directory offset #directoryOffset ending at #position writes only the classic end record"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        records.@position = position

        when:
        records.writeEndRecords(count, directoryOffset)

        then:
        def bytes = output.toByteArray()
        def end = classicEnd(bytes, 0)
        verifyAll {
            bytes.length == CLASSIC_END_SIZE
            end.signature == END_SIGNATURE
            end.entries == count
            end.size == position - directoryOffset
            end.offset == directoryOffset
            records.position() == position + bytes.length
        }

        where:
        count                 | directoryOffset | position
        1                     | 100L            | 200L
        LARGEST_CLASSIC_COUNT | 0L              | ARBITRARY_POSITION
        1                     | CLASSIC_LIMIT   | CLASSIC_LIMIT + 7
        1                     | 0L              | CLASSIC_LIMIT
    }

    def "writeEndRecords of #count entries with directory offset #directoryOffset ending at #position writes the ZIP64 records and the classic fields #classicCount, #classicSize and #classicOffset"() {
        given:
        def output = new ByteArrayOutputStream()
        def records = new ZipRecords(output)
        records.@position = position

        when:
        records.writeEndRecords(count, directoryOffset)

        then:
        def bytes = output.toByteArray()
        def tail = zip64Tail(bytes, 0)
        verifyAll {
            bytes.length == ZIP64_TAIL_BYTES
            tail.signature == ZIP64_END_SIGNATURE
            tail.remainingBytes == ZIP64_END_REMAINING_BYTES
            tail.versionMade == ZIP64_VERSION
            tail.versionNeeded == ZIP64_VERSION
            tail.disk == 0
            tail.directoryDisk == 0
            tail.entriesOnDisk == count
            tail.entries == count
            tail.size == position - directoryOffset
            tail.offset == directoryOffset
            tail.locatorSignature == ZIP64_LOCATOR_SIGNATURE
            tail.locatorDisk == 0
            tail.zip64RecordOffset == position
            tail.locatorDisks == 1
            tail.classic.signature == END_SIGNATURE
            tail.classic.entries == classicCount
            tail.classic.size == classicSize
            tail.classic.offset == classicOffset
            records.position() == position + bytes.length
        }

        where:
        count                | directoryOffset | position            || classicCount         | classicSize | classicOffset
        SMALLEST_ZIP64_COUNT | 0L              | ARBITRARY_POSITION  || ALL_ONES_ENTRY_COUNT | 50L         | 0L
        1                    | ZIP64_THRESHOLD | ZIP64_THRESHOLD + 7 || 1                    | 7L          | ALL_ONES
        1                    | 0L              | ZIP64_THRESHOLD     || 1                    | ALL_ONES    | 0L
        HUGE_COUNT           | ZIP64_THRESHOLD | 2 * ZIP64_THRESHOLD || ALL_ONES_ENTRY_COUNT | ALL_ONES    | ALL_ONES
    }
}
