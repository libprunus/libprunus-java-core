package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.*
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength
import static org.libprunus.ai.construction.fixture.ConstructionEntryPoint.CONFIGURED
import static org.libprunus.ai.construction.fixture.ConstructionEntryPoint.DEFAULT
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ToolNameInputSpec extends Specification {
    private static final Bytes HASH = Bytes.copyOf((0..31) as byte[])
    private static final String FALLBACK = 'tool_aaaqeayeaudaocajbifqydiob4ibceqtcqkrmfyydenbwha5dypq'

    def "the source tool name keeps its provider spelling before projection"() {
        given:
        def source = 'Lire Café'
        def hash = Bytes.copyOf(new byte[32])

        when:
        def input = new ToolNameInput(source, hash, bounds)

        then:
        input.reference() == source

        where:
        bounds << [ConstructionBounds.PROFILE, ConstructionBounds.builder()
            .identifierAlphabet(ConstructionBounds.IdentifierAlphabet.UNRESTRICTED).build()]
    }

    def "retains the original reference and content hash at the #entry #limit unit limit"(ConstructionEntryPoint entry, int limit) {
        given:
        String reference = 'r' * (limit - 2) + '🪁'
        def bounds = withIdentifierLength(limit)

        when:
        def input = entry.invoke({ new ToolNameInput(reference, HASH) }, { new ToolNameInput(reference, HASH, bounds) })
        def equal = new ToolNameInput(reference, Bytes.copyOf(HASH.toArray()), bounds)
        def different = new ToolNameInput('s' + reference.substring(1), HASH, bounds)
        def otherHash = new ToolNameInput(reference, Bytes.copyOf(new byte[32]), bounds)

        then:
        verifyAll {
            input.reference() == reference
            input.contentHash() == HASH
            input == equal
            input.hashCode() == equal.hashCode()
            input != different
            input != otherHash
        }

        where:
        entry | limit
        DEFAULT                      | 256
        CONFIGURED                   | 16
        CONFIGURED                   | 257
    }

    def "refuses #scenario at the #entry reference bound under the first applicable text rule"(ConstructionEntryPoint entry, int limit, int length, String fill, String scenario, RefusalRule rule) {
        given:
        String probe = 'naming-probe'
        String reference = probe + (fill * (length - 1 - probe.length())) + UNPAIRED_HIGH_SURROGATE
        def bounds = withIdentifierLength(limit)
        def log = new RefusalLogCapture()

        when:
        entry.invoke({ new ToolNameInput(reference, HASH) }, { new ToolNameInput(reference, HASH, bounds) })

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), 'tool name reference', probe)

        cleanup:
        log?.close()

        where:
        entry | limit | length | fill | scenario || rule | message
        DEFAULT                      | 256       | 257        | 'x'         | 'overlong malformed'         || RefusalRule.UTF16_LENGTH_LIMIT | 'Tool name reference exceeds the UTF-16 length limit'
        CONFIGURED                   | 16        | 17         | 'x'         | 'overlong malformed'         || RefusalRule.UTF16_LENGTH_LIMIT | 'Tool name reference exceeds the UTF-16 length limit'
        CONFIGURED                   | 257       | 258        | 'x'         | 'overlong malformed'         || RefusalRule.UTF16_LENGTH_LIMIT | 'Tool name reference exceeds the UTF-16 length limit'
        CONFIGURED                   | 16        | 16         | 'x'         | 'in-range malformed'         || RefusalRule.UNPAIRED_SURROGATE | 'Tool name reference contains an unpaired surrogate'
    }

    def "refuses a #size byte hash before publishing a name input"(int size) {
        given:
        def hash = Bytes.copyOf(new byte[size])
        def log = new RefusalLogCapture()

        when:
        new ToolNameInput('valid-reference', hash)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Tool content hash must be 32 bytes'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'tool content hash')

        cleanup:
        log?.close()

        where:
        size << [0, 31, 33]
    }

    def "derives the name for #scenario at the registered 57-character cap"(String scenario, String reference, String expected) {
        given:
        def original = entry()
        def catalog = ModelCatalog.assemble([(original.registration().identity().key()): original.registration().identity()],
            [original], namingLimits(57))

        when:
        def result = catalog.toolName(NAMING_RULE, new ToolNameInput(reference, HASH))

        then:
        result == expected

        where:
        scenario | reference || expected
        'allowed ASCII'          | 'Ab9_-zZ0'                || 'Ab9_-zZ0'
        'supplementary scalar'   | 'A/🪁éZ'                   || 'A___Z'
        'empty reference'        | ''                        || FALLBACK
        'exact limit'            | 'Z' * 57                  || 'Z' * 57
        'over limit'             | 'Z' * 58                  || FALLBACK
    }
}
