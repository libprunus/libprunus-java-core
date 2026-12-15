package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocatedBytes
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonWritingFixture.array
import static org.libprunus.json.fixture.JsonWritingFixture.text

import spock.lang.Specification

class JsonOutputPerformanceSpec extends Specification {

    static final int LARGE_OUTPUT_SIZE = 16_777_216
    static final int WRITE_CHUNK_SIZE = 65_536
    static final long SEAL_ALLOCATION_LIMIT = 65_536L
    static final int LARGE_RUN_LENGTH = 1_000_000
    static final long DIGEST_ONLY_ALLOCATION_LIMIT = 262_144L

    def setup() {
        assert allocationProbeIsLive()
    }

    def "a digest-only output never creates a byte store while a bytes output does"() {
        given:
        def measureWrite = { JsonArray value, JsonOutput output ->
            def before = allocatedBytes()
            JsonWriter.canonical(value, 2_000_000L, output)
            allocatedBytes() - before
        }
        def warmUpRoot = array(text('b' * LARGE_RUN_LENGTH))
        3.times {
            measureWrite(warmUpRoot, JsonOutput.digestOnly(Sha256Sink.open()))
            measureWrite(warmUpRoot, JsonOutput.bytes())
        }
        def run = 'a' * LARGE_RUN_LENGTH
        def root = array(text(run))
        def digestOutput = JsonOutput.digestOnly(Sha256Sink.open())
        def bytesOutput = JsonOutput.bytes()

        when:
        def digestAllocation = measureWrite(root, digestOutput)
        def bytesAllocation = measureWrite(root, bytesOutput)

        then:
        verifyAll {
            digestAllocation < DIGEST_ONLY_ALLOCATION_LIMIT
            bytesAllocation >= LARGE_RUN_LENGTH
        }
    }

    def "sealing a large bytes output hands over its storage with zero full copies"() {
        given:
        def output = JsonOutput.bytes()
        def chunk = new byte[WRITE_CHUNK_SIZE]
        Arrays.fill(chunk, (byte) 0x61)
        for (int index = 0; index < LARGE_OUTPUT_SIZE.intdiv(WRITE_CHUNK_SIZE); index++) {
            output.write(chunk, chunk.length)
        }
        def before = allocatedBytes()

        when:
        def result = output.complete()
        def allocated = allocatedBytes() - before

        then:
        verifyAll {
            result instanceof JsonWriteResult.Written
            ((JsonWriteResult.Written) result).utf8().size() == LARGE_OUTPUT_SIZE
            allocated < SEAL_ALLOCATION_LIMIT
            allocated < LARGE_OUTPUT_SIZE
        }
    }
}
