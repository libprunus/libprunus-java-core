package org.libprunus.ai.catalog

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength

import org.libprunus.ai.identity.ProtocolId
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ProtocolBlockPositionSpec extends Specification {
    def "retains a protocol block path at the UTF-16 cap"() {
        given:
        def protocol = new ProtocolId('kite-protocol')
        def path = 'x'.repeat(Bytes.MAXIMUM_SIZE - 2) + '🪁'

        when:
        def position = new ProtocolBlockPosition(protocol, path)

        then:
        boolean pathMatches = position.path() == path
        pathMatches
    }

    def "rejects the first UTF-16 unit over the protocol block path cap"() {
        given:
        def protocol = new ProtocolId('kite-protocol')
        def path = 'x'.repeat(Bytes.MAXIMUM_SIZE - 1) + '🪁'

        when:
        new ProtocolBlockPosition(protocol, path)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Protocol block path exceeds the UTF-16 length limit'
    }

    def "configured protocol identifier retains the inclusive #cap unit limit"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap

        when:
        def value = new ProtocolBlockPosition(new ProtocolId(text, bounds), 'content')

        then:
        value.protocol().text() == text

        where:
        cap << [32, 257]
    }

    def "configured protocol identifier refuses the first unit over #cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new ProtocolId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [32, 257]
    }

    def "block position equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new ProtocolBlockPosition(new ProtocolId('structured'), 'content')
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new ProtocolBlockPosition(new ProtocolId('structured', bounds), 'content')
            case Difference.PROTOCOL -> new ProtocolBlockPosition(new ProtocolId('streamed', bounds), 'content')
            case Difference.PATH -> new ProtocolBlockPosition(new ProtocolId('structured', bounds), 'summary')
            case Difference.ABSENT -> null
            default -> throw new AssertionError(component)
        }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        component || equal
        Difference.EQUIVALENT_COMPONENTS || true
        Difference.PROTOCOL || false
        Difference.PATH || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        PROTOCOL,
        PATH,
        ABSENT
    }
}
