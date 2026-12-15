package org.libprunus.core.bytes

import static org.libprunus.core.bytes.fixture.BytesFixture.appendFrom

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import org.libprunus.core.bytes.fixture.RefusalLog
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class BytesBuilderRefusalIntegrationSpec extends Specification {

    private static final int MAXIMUM_SIZE = Bytes.MAXIMUM_SIZE
    private static final int SMALL_HINT = 4
    private static final String PRIVATE_CONTENT = 'private-append-content'

    def "a capacity hint of #hint is refused as out of range"() {
        given:
        def log = new RefusalLog()

        when:
        BytesBuilder.withCapacityHint(hint)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'capacity hint out of range'
        log.recordedOnly('byte storage refused: rule=BYTE_LIMIT operation=withCapacityHint')

        cleanup:
        log?.close()

        where:
        hint << [-1, Integer.MIN_VALUE, MAXIMUM_SIZE + 1, Integer.MAX_VALUE]
    }

    def "withCapacityHint refuses a configured maximum of #maximumBytes and logs the configuration rule once"() {
        given:
        def log = new RefusalLog()

        when:
        BytesBuilder.withCapacityHint(SMALL_HINT, maximumBytes)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'maximumBytes out of range'
        log.recordedOnly('byte storage refused: rule=BYTE_LIMIT_CONFIGURATION operation=withCapacityHint')

        cleanup:
        log?.close()

        where:
        maximumBytes << [-1, Integer.MAX_VALUE - 7]
    }

    def "withCapacityHint accepts the highest supported configured byte limit without filling the builder"() {
        given:
        def log = new RefusalLog()

        when:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT, Integer.MAX_VALUE - 8)

        then:
        builder.seal().size() == 0
        log.isEmpty()

        cleanup:
        log?.close()
    }

    def "a capacity hint above an explicit lowered byte limit is refused and logs the byte rule once"() {
        given:
        def log = new RefusalLog()

        when:
        BytesBuilder.withCapacityHint(33, 32)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'capacity hint out of range'
        log.recordedOnly('byte storage refused: rule=BYTE_LIMIT operation=withCapacityHint')

        cleanup:
        log?.close()
    }

    def "#overload exceeding the #budget byte limit logs once without changing the builder or consuming the source"() {
        given:
        def builder = budget == 'default' ? BytesBuilder.withCapacityHint(1) : BytesBuilder.withCapacityHint(1, limit)
        builder.append([5] as byte[], 0, 1)
        def source = new byte[limit + 1]
        def sentinel = PRIVATE_CONTENT.getBytes(StandardCharsets.UTF_8)
        System.arraycopy(sentinel, 0, source, 1, sentinel.length)
        def buffer = ByteBuffer.wrap(source).position(1)
        def log = new RefusalLog()

        when:
        appendFrom(builder, overload, buffer)

        then:
        thrown(IllegalArgumentException)
        verifyAll {
            builder.size() == 1
            builder.seal().toArray() == ([5] as byte[])
            buffer.position() == 1
            log.recordedOnly('byte storage refused: rule=BYTE_LIMIT operation=append')
        }

        cleanup:
        log?.close()

        where:
        overload | budget    | limit
        'array'  | 'default' | MAXIMUM_SIZE
        'buffer' | 'default' | MAXIMUM_SIZE
        'array'  | 'lowered' | 32
        'buffer' | 'lowered' | 32
    }

    def "appending a slice with #description throws IndexOutOfBoundsException and keeps the earlier content"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        builder.append([1, 2] as byte[], 0, 2)
        def source = ByteBuffer.wrap([7, 8, 9] as byte[]).position(1)
        def log = new RefusalLog()

        when:
        builder.append(source.array(), offset, length)

        then:
        thrown(IndexOutOfBoundsException)
        verifyAll {
            builder.size() == 2
            builder.seal().toArray() == ([1, 2] as byte[])
            source.position() == 1
            source.array() == ([7, 8, 9] as byte[])
            log.recordedOnly('byte storage refused: rule=SOURCE_RANGE operation=append')
        }

        cleanup:
        log?.close()

        where:
        description                  | offset | length
        'a negative offset'          | -1     | 1
        'a negative length'          | 0      | -1
        'an offset past the array'   | 4      | 0
        'a slice running past the end' | 2    | 2
    }

    def "#operation throws IllegalStateException after seal and the sealed content stays unchanged"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        builder.append([1, 2] as byte[], 0, 2)
        def sealed = builder.seal()
        def log = new RefusalLog()

        when:
        builder."$operation"(*arguments)

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'builder is sealed'
        sealed.toArray() == ([1, 2] as byte[])
        arguments.findAll { it instanceof ByteBuffer }*.position() == expectedBufferPositions
        log.recordedOnly("byte storage refused: rule=BUILDER_SEALED operation=$operation")

        cleanup:
        log?.close()

        where:
        operation | arguments                            || expectedBufferPositions
        'append'  | [[3] as byte[], 0, 1]                 || []
        'append'  | [ByteBuffer.wrap([3] as byte[])]      || [0]
        'size'    | []                                   || []
        'seal'    | []                                   || []
    }

    def "a length-prefixed append throws IllegalStateException after seal and the sealed content stays unchanged"() {
        given:
        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        builder.append([1, 2] as byte[], 0, 2)
        def sealed = builder.seal()
        def log = new RefusalLog()

        when:
        builder.appendLengthPrefixedUtf8(PRIVATE_CONTENT)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'builder is sealed'
            sealed.toArray() == ([1, 2] as byte[])
            log.recordedOnly('byte storage refused: rule=BUILDER_SEALED operation=append')
        }

        cleanup:
        log?.close()
    }
}
