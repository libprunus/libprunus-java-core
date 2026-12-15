package org.libprunus.ai.request

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.request.fixture.RequestTestData.DIGEST_BYTES

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ToolReferenceSpec extends Specification {
    def "retains a tool content digest of the required length"() {
        given:
        def digest = Bytes.copyOf(new byte[DIGEST_BYTES])

        when:
        def reference = new ToolReference('read-kite', digest)

        then:
        reference.contentHash() == digest
    }

    def "retains an unprojected provider tool name under either registered-key alphabet"() {
        given:
        def name = 'Lire Café'
        def digest = Bytes.copyOf(new byte[DIGEST_BYTES])

        when:
        def reference = new ToolReference(name, digest, bounds)

        then:
        reference.name() == name

        where:
        bounds << [PROFILE, unrestrictedIdentifiers()]
    }

    def "rejects a tool content digest of #length bytes"() {
        given:
        def digest = Bytes.copyOf(new byte[length])

        when:
        new ToolReference('read-kite', digest)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Tool content hash must be 32 bytes'

        where:
        length << [DIGEST_BYTES - 1, DIGEST_BYTES + 1]
    }

    def "configured tool name retains the inclusive #cap unit limit"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap

        when:
        def value = new ToolReference(text, Bytes.copyOf(new byte[DIGEST_BYTES]), bounds)

        then:
        value.name() == text

        where:
        cap << [32, 257]
    }

    def "configured tool name refuses the first unit over #cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new ToolReference(text, Bytes.copyOf(new byte[DIGEST_BYTES]), bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [32, 257]
    }

    def "tool reference equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = new ToolReference('lookup', Bytes.copyOf(new byte[DIGEST_BYTES]))
        def compared = switch (component) {
            case Difference.EQUIVALENT_COMPONENTS -> new ToolReference('lookup', Bytes.copyOf(new byte[DIGEST_BYTES]), bounds)
            case Difference.NAME -> new ToolReference('inspect', original.contentHash(), bounds)
            case Difference.DIGEST -> new ToolReference('lookup', Bytes.copyOf(HexFormat.of().parseHex('01' + '00' * (DIGEST_BYTES - 1))), bounds)
            case Difference.ABSENT -> null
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
        Difference.NAME || false
        Difference.DIGEST || false
        Difference.ABSENT || false
    }
    private enum Difference {
        EQUIVALENT_COMPONENTS,
        NAME,
        DIGEST,
        ABSENT
    }
}
