package org.libprunus.core.bytes

import static org.libprunus.core.bytes.fixture.AllocationProbe.allocatedBytes
import static org.libprunus.core.bytes.fixture.AllocationProbe.allocationProbeIsLive

import org.libprunus.core.bytes.fixture.BytesFixture
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class BytesPerformanceSpec extends Specification {

    static final int MAXIMUM_SIZE = Bytes.MAXIMUM_SIZE
    static final int SHORT_CARRIER_SIZE = 16
    static final int CALL_REPETITIONS = 1_000
    static final long ALLOCATION_BYTES_PER_CALL_LIMIT = 1_024
    static final long REFUSED_COPY_ALLOCATION_LIMIT = MAXIMUM_SIZE.intdiv(2)

    def setup() {
        assert allocationProbeIsLive()
    }

    def "copyOf of an at-bound array copies the content exactly once"() {
        given:
        def source = BytesFixture.atBound()
        def before = allocatedBytes()

        when:
        def bytes = Bytes.copyOf(source)
        def allocated = allocatedBytes() - before

        then:
        verifyAll {
            bytes.size() == MAXIMUM_SIZE
            allocated >= MAXIMUM_SIZE
            allocated < 2L * MAXIMUM_SIZE
        }
    }

    def "copyOf one byte over the absolute bound throws IllegalArgumentException naming the length and the bound and allocates no copy"() {
        given:
        def source = BytesFixture.overBound()
        String expectedMessage = "Bytes length ${source.length} exceeds the bound ${MAXIMUM_SIZE}"
        long allocated
        def before = allocatedBytes()

        when:
        try {
            Bytes.copyOf(source)
        } finally {
            allocated = allocatedBytes() - before
        }

        then:
        def ex = thrown(IllegalArgumentException)
        verifyAll {
            ex.message == expectedMessage
            allocated < REFUSED_COPY_ALLOCATION_LIMIT
        }
    }

    def "copyOf refuses a lowered limit before allocating an owned copy"() {
        given:
        def source = new byte[MAXIMUM_SIZE.intdiv(4)]
        int limit = source.length - 1
        String expectedMessage = "Bytes length ${source.length} exceeds the bound ${limit}"
        long allocated
        def before = allocatedBytes()

        when:
        try {
            Bytes.copyOf(source, limit)
        } finally {
            allocated = allocatedBytes() - before
        }

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == expectedMessage
            allocated < source.length
        }
    }

    def "size allocates a bounded amount per call for a carrier of #carrierSize bytes"() {
        given:
        def carrier = Bytes.copyOf(new byte[carrierSize])
        warmUp(carrier)

        when:
        def allocation = allocationPerCall { carrier.size() }

        then:
        allocation < ALLOCATION_BYTES_PER_CALL_LIMIT

        where:
        carrierSize << [SHORT_CARRIER_SIZE, MAXIMUM_SIZE]
    }

    def "asReadOnlyBuffer allocates a bounded amount per call for a carrier of #carrierSize bytes"() {
        given:
        def carrier = Bytes.copyOf(new byte[carrierSize])
        warmUp(carrier)

        when:
        def allocation = allocationPerCall { carrier.asReadOnlyBuffer() }

        then:
        allocation < ALLOCATION_BYTES_PER_CALL_LIMIT

        where:
        carrierSize << [SHORT_CARRIER_SIZE, MAXIMUM_SIZE]
    }

    def "asReadOnlyBuffer allocation does not grow between a short and an at-bound carrier while one full copy does"() {
        given:
        def shortCarrier = Bytes.copyOf(new byte[SHORT_CARRIER_SIZE])
        def boundCarrier = Bytes.copyOf(BytesFixture.atBound())
        warmUp(shortCarrier)
        warmUp(boundCarrier)

        when:
        def shortViewAllocation = allocationPerCall { shortCarrier.asReadOnlyBuffer() }
        def boundViewAllocation = allocationPerCall { boundCarrier.asReadOnlyBuffer() }
        def before = allocatedBytes()
        boundCarrier.toArray()
        def boundCopyAllocation = allocatedBytes() - before

        then:
        verifyAll {
            boundViewAllocation - shortViewAllocation < ALLOCATION_BYTES_PER_CALL_LIMIT
            boundCopyAllocation >= MAXIMUM_SIZE
        }
    }

    private static void warmUp(Bytes bytes) {
        for (int index = 0; index < CALL_REPETITIONS; index++) {
            bytes.size()
            bytes.asReadOnlyBuffer()
        }
    }

    private static long allocationPerCall(Closure<?> call) {
        def before = allocatedBytes()
        for (int index = 0; index < CALL_REPETITIONS; index++) {
            call.call()
        }
        (allocatedBytes() - before).intdiv(CALL_REPETITIONS)
    }
}
