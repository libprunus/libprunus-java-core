package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocatedBytes
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonReaderFixture.bytesOf
import static org.libprunus.json.fixture.JsonReaderFixture.concat
import static org.libprunus.json.fixture.JsonReaderFixture.utf8

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class JsonReaderPerformanceIntegrationSpec extends Specification {

    private static final int FIRST_TOKENS_ALLOCATION_LIMIT = 1_048_576
    private static final int LARGE_INPUT_BYTES = 4_194_304

    def "opening a reader over a large carrier and reading its first tokens allocates far less than the carrier"() {
        given:
        assert allocationProbeIsLive()
        def measureFirstTokens = { Bytes input ->
            def before = allocatedBytes()
            def cursor = JsonReader.open(input, new JsonLimits(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, 4)).cursor()
            3.times { cursor.next() }
            def allocated = allocatedBytes() - before
            [cursor, allocated]
        }
        measureFirstTokens(bytesOf(utf8('[2]')))
        def content = concat(utf8('[1]'), utf8(' ' * LARGE_INPUT_BYTES))
        def carrier = bytesOf(content)

        when:
        def (cursor, allocated) = measureFirstTokens(carrier)

        then:
        verifyAll {
            cursor.token() == JsonToken.END_ARRAY
            allocated < FIRST_TOKENS_ALLOCATION_LIMIT
        }
    }
}
