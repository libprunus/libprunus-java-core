package org.libprunus.file

import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OpenedInputs
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipChannelSpec extends Specification {
    private static final byte[] CONTENT = 'abcdefghij'.getBytes('US-ASCII')

    private static final int READ_LENGTH = 4

    enum Operation { READ, POSITION, SET_POSITION, SIZE, WRITE, TRUNCATE }

    @TempDir Path directory
    @AutoCleanup final OpenedInputs opened = new OpenedInputs()

    private static OfficeZipEndRecords.Validated validated(long end) {
        new OfficeZipEndRecords.Validated(new OfficeZipDirectory(0, 0, 0), end - OfficeZipRecords.END_RECORD_BYTES)
    }

    private OfficeZipChannel channel(byte[] bytes = CONTENT, long end = bytes.length, FileInspectionBudget budget = new FileInspectionBudgetBuilder().build()) {
        new OfficeZipChannel(opened.open(directory, bytes, budget).input, validated(end))
    }

    def "reads sequentially from the current position and advances it by the bytes read"() {
        given:
        def channel = channel()
        def buffer = ByteBuffer.allocate(READ_LENGTH)
        channel.read(buffer)
        buffer.clear()

        when:
        int second = channel.read(buffer)

        then:
        verifyAll {
            second == READ_LENGTH
            new String(buffer.array(), 'US-ASCII') == 'efgh'
            channel.position() == 2 * READ_LENGTH
        }
    }

    def "the first read returns the leading bytes and advances the position"() {
        given:
        def channel = channel()
        def buffer = ByteBuffer.allocate(READ_LENGTH)

        when:
        int first = channel.read(buffer)

        then:
        verifyAll {
            first == READ_LENGTH
            new String(buffer.array(), 'US-ASCII') == 'abcd'
            channel.position() == READ_LENGTH
        }
    }

    def "reports end of data exactly at the size and stays at that position"() {
        given:
        def channel = channel()
        channel.position(CONTENT.length)

        when:
        int count = channel.read(ByteBuffer.allocate(4))

        then:
        verifyAll {
            count == -1
            channel.position() == CONTENT.length
        }
    }

    def "past the end it reports end of data for a destination with room and zero for a full one"() {
        given:
        def channel = channel()
        channel.position(CONTENT.length + 5)
        def full = ByteBuffer.allocate(2)
        full.position(2)

        expect:
        channel.read(ByteBuffer.allocate(4)) == -1
        channel.read(full) == 0
        channel.position() == CONTENT.length + 5
    }

    def "a zero length read does not move the position"() {
        given:
        def channel = channel()
        def full = ByteBuffer.allocate(0)

        expect:
        channel.read(full) == 0
        channel.position() == 0
    }

    def "a healthy channel verifies quietly"() {
        given:
        def channel = channel()

        when:
        channel.verifyReadable()

        then:
        noExceptionThrown()
    }

    def "a read failure is remembered and rethrown by verifyReadable"() {
        given:
        Path file = Files.write(directory.resolve('shrinking.bin'), CONTENT)
        def input = new FileInspectionInput(file, new FileInspectionBudgetBuilder().build())
        def channel = new OfficeZipChannel(input, validated(CONTENT.length))
        Files.write(file, new byte[2])
        channel.position(5)
        IOException failure = null
        try {
            channel.read(ByteBuffer.allocate(4))
        } catch (IOException thrown) {
            failure = thrown
        }

        when:
        channel.verifyReadable()

        then:
        IOException remembered = thrown()
        remembered.is(failure)

        cleanup:
        input.close()
    }

    def "positions are set and returned"() {
        given:
        def channel = channel()

        expect:
        channel.position(3).is(channel)
        channel.position() == 3
        channel.position(0).position() == 0
    }

    def "a negative position is refused without changing the current one"() {
        given:
        def channel = channel()
        channel.position(3)

        when:
        channel.position(-1)

        then:
        thrown(IllegalArgumentException)
        channel.position() == 3
    }

    def "size is the input size and a write is refused"() {
        given:
        def channel = channel()

        when:
        channel.write(ByteBuffer.allocate(1))

        then:
        thrown(NonWritableChannelException)
        channel.size() == CONTENT.length
    }

    def "a truncation is refused and leaves the size"() {
        given:
        def channel = channel()

        when:
        channel.truncate(1)

        then:
        thrown(NonWritableChannelException)
        channel.size() == CONTENT.length
    }

    def "once closed every operation refuses with a closed channel failure and the channel reports closed"() {
        given:
        def channel = channel()
        channel.close()

        when:
        switch (operation) {
            case Operation.READ -> channel.read(ByteBuffer.allocate(1))
            case Operation.POSITION -> channel.position()
            case Operation.SET_POSITION -> channel.position(1)
            case Operation.SIZE -> channel.size()
            case Operation.WRITE -> channel.write(ByteBuffer.allocate(1))
            case Operation.TRUNCATE -> channel.truncate(1)
        }

        then:
        thrown(ClosedChannelException)
        !channel.open

        where:
        operation << Operation.values().toList()
    }

    def "the channel ends at the end of the accepted end record even when the file continues"() {
        given:
        def channel = channel(CONTENT, 4)
        def buffer = ByteBuffer.allocate(10)

        when:
        int count = channel.read(buffer)

        then:
        verifyAll {
            count == 4
            new String(buffer.array(), 0, 4, 'US-ASCII') == 'abcd'
            channel.size() == 4
            channel.read(ByteBuffer.allocate(2)) == -1
            channel.position() == 4
        }
    }

    def "a fresh channel is open"() {
        expect:
        channel().open
    }

    def "a read from the middle of the bounded range stops at the end of the range"() {
        given:
        def channel = channel(CONTENT, 4)
        channel.position(2)
        def buffer = ByteBuffer.allocate(10)

        expect:
        channel.read(buffer) == 2
        new String(buffer.array(), 0, 2, 'US-ASCII') == 'cd'
        channel.position() == 4
    }
}
