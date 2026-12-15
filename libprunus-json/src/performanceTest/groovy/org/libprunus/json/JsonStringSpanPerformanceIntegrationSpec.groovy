package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes
import static org.libprunus.json.fixture.StringSpanFixture.LITERAL

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class JsonStringSpanPerformanceIntegrationSpec extends Specification {

    private static final int MINIMUM_SPAN_OBJECT_BYTES = 24
    private static final int SMALL_LITERAL_COUNT = 50

    private static String arrayOf(String element, int count) {
        '[' + ([element] * count).join(',') + ']'
    }

    private static void advanceOnly(Bytes input, boolean askForSpans) {
        def cursor = JsonReader.open(input, new JsonLimits(1_000_000L, 4)).cursor()
        while (cursor.next()) {
            if (askForSpans) {
                cursor.stringSpan()
            }
        }
    }

    def "the probe sees span allocation: asking for spans on every literal allocates at least one span object per literal more than reading without asking"() {
        given:
        assert allocationProbeIsLive()
        def small = utf8Bytes(arrayOf(LITERAL, SMALL_LITERAL_COUNT))
        def large = utf8Bytes(arrayOf(LITERAL, 2 * SMALL_LITERAL_COUNT))

        when:
        def growthWithoutSpans = allocationOf { advanceOnly(large, false) } - allocationOf { advanceOnly(small, false) }
        def growthWithSpans = allocationOf { advanceOnly(large, true) } - allocationOf { advanceOnly(small, true) }

        then:
        verifyAll {
            growthWithoutSpans > 0
            growthWithSpans - growthWithoutSpans >= SMALL_LITERAL_COUNT * MINIMUM_SPAN_OBJECT_BYTES
        }
    }
}
