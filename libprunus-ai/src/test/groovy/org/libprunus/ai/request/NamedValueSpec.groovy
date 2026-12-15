package org.libprunus.ai.request

import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_LOW_SURROGATE
import static org.libprunus.ai.request.fixture.RequestTestData.WIRE_TEXT

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class NamedValueSpec extends Specification {
    def "preserves a binding name containing a supplementary character and line ending"() {
        given:
        def value = new JsonString('inventory')

        when:
        def binding = new NamedValue(WIRE_TEXT, value)

        then:
        verifyAll {
            binding.name() == WIRE_TEXT
            binding.value() == value
        }
    }

    def "a binding requires its value"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new NamedValue('kite', null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Binding value is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'binding value')

        cleanup:
        log?.close()
    }

    def "accepts the binding name at its UTF-16 limit"() {
        given:
        def name = 'x'.repeat(Bytes.MAXIMUM_SIZE - 2) + '🪁'

        when:
        def binding = new NamedValue(name, new JsonString('inventory'))

        then:
        boolean nameMatches = binding.name() == name
        nameMatches
    }

    def "rejects a binding name with #scenario"() {
        given:
        def name = prefix + surrogate

        when:
        new NamedValue(name, new JsonString('inventory'))

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message

        where:
        scenario                       | prefix                          | surrogate               || message
        'an isolated high surrogate'   | 'Kite '                         | UNPAIRED_HIGH_SURROGATE || 'Text contains an unpaired surrogate'
        'an isolated low surrogate'    | 'Kite '                         | UNPAIRED_LOW_SURROGATE  || 'Text contains an unpaired surrogate'
        'text beyond the UTF-16 limit'  | 'x'.repeat(Bytes.MAXIMUM_SIZE)  | UNPAIRED_HIGH_SURROGATE || 'Text exceeds the UTF-16 length limit'
    }

    def "rejects the first UTF-16 unit over the binding name limit"() {
        given:
        def name = 'x'.repeat(Bytes.MAXIMUM_SIZE - 1) + '🪁'

        when:
        new NamedValue(name, new JsonString('inventory'))

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Text exceeds the UTF-16 length limit'
    }
    def "rendering a binding omits the caller's JSON value"() {
        given:
        def marker = 'private kite inventory'
        def binding = new NamedValue('catalog', new JsonString(marker))

        when:
        def rendered = binding.toString()

        then:
        !rendered.contains(marker)
    }
}
