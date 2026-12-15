package org.libprunus.ai.logging

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.request.fixture.RequestTestData.boundedOfferedTools
import static org.libprunus.ai.request.fixture.RequestTestData.generationBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.instructionBindings
import static org.libprunus.ai.request.fixture.RequestTestData.utf8
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.Embedding
import org.libprunus.ai.request.InlineMedia
import org.libprunus.ai.request.MediaType
import org.libprunus.ai.request.ToolReference
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RequestRefusalLoggingIntegrationSpec extends Specification {
    def "request input refuses #scenario and records the exact rule and field"() {
        given:
        def log = new RefusalLogCapture()

        when:
        switch (scenario) {
            case RequestFailure.TOOL_HASH -> new ToolReference(PROBE, utf8(PROBE))
            case RequestFailure.OUTPUT_TOKENS -> generationBuilder(maximumOutputTokens: 0).build()
            case RequestFailure.EMBEDDING_DIMENSION -> new Embedding([PROBE], Optional.of(0))
            case RequestFailure.EMPTY_MEDIA -> InlineMedia.builder().type(new MediaType('image/png'))
                    .content(Bytes.copyOf(new byte[0])).contentHash(Bytes.copyOf(new byte[32])).build()
            case RequestFailure.MEDIA_DIGEST -> InlineMedia.builder().type(new MediaType('image/png'))
                    .content(utf8(PROBE)).contentHash(utf8(PROBE)).build()
            case RequestFailure.DUPLICATE_SEARCH_DOMAINS -> new SearchDomains.Named([new DomainName('example.org'), new DomainName('example.org')])
            default -> throw new AssertionError(scenario)
        }

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject)
        for (String probe : expectedProbes) {
            log.assertProbeAbsent(probe)
        }

        cleanup:
        log?.close()

        where:
        scenario                  || message                                                             | rule         | subject | expectedProbes
        RequestFailure.TOOL_HASH               || 'Tool content hash must be 32 bytes'                                 | RefusalRule.CONSTRAINT | 'tool content hash' | [PROBE]
        RequestFailure.OUTPUT_TOKENS           || 'Maximum output tokens must be positive'                            | RefusalRule.POSITIVE   | 'maximum output tokens' | []
        RequestFailure.EMBEDDING_DIMENSION     || 'Requested embedding dimension must be positive'                    | RefusalRule.POSITIVE   | 'requested embedding dimension' | [PROBE]
        RequestFailure.EMPTY_MEDIA             || 'Inline media requires nonempty content and a 32-byte SHA-256 digest' | RefusalRule.NONEMPTY   | 'inline media content' | []
        RequestFailure.MEDIA_DIGEST            || 'Inline media requires nonempty content and a 32-byte SHA-256 digest' | RefusalRule.CONSTRAINT | 'inline media content hash' | [PROBE]
        RequestFailure.DUPLICATE_SEARCH_DOMAINS || 'Search domains must be unique'                                     | RefusalRule.CONSTRAINT | 'search domains' | []
    }

    def "invalid DNS input #scenario identifies the refused field without logging the supplied name"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new DomainName(input)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject)
        for (String probe : expectedProbes) {
            log.assertProbeAbsent(probe)
        }

        cleanup:
        log?.close()

        where:
        scenario       | input                               || message                                        | rule            | subject | expectedProbes
        'missing'      | null                                  || 'Domain name is required'                      | RefusalRule.REQUIRED      | 'domain name' | []
        'wire length'  | PROBE + 'a' * 254                   || 'Domain name exceeds the wire length limit'    | RefusalRule.LIMIT_EXCEEDED         | 'domain name' | [PROBE]
        'character'    | PROBE + '_.example.org'             || 'Domain name contains an invalid character'    | RefusalRule.INVALID_INPUT | 'domain name' | [PROBE]
        'empty label'  | PROBE + '..example.org'             || 'Domain name contains a label of invalid length' | RefusalRule.INVALID_INPUT | 'domain label' | [PROBE]
        'long label'   | PROBE + 'a' * 64 + '.example.org'   || 'Domain name contains a label of invalid length' | RefusalRule.INVALID_INPUT | 'domain label' | [PROBE]
        'leading dash' | '-' + PROBE + '.example.org'        || 'Domain label starts or ends with a hyphen'     | RefusalRule.CONSTRAINT    | 'domain label' | [PROBE]
        'trailing dash' | PROBE + '-.example.org'             || 'Domain label starts or ends with a hyphen'     | RefusalRule.CONSTRAINT    | 'domain label' | [PROBE]
    }

    def "missing instruction bounds emit one required-field refusal"() {
        given:
        def log = new RefusalLogCapture()
        def fields = [entries: [], bounds: null]

        when:
        instructionBindings(fields)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Construction bounds are required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'construction bounds')

        cleanup:
        log?.close()
    }

    def "#field exceeding the shared item cap logs the owning field before traversal"() {
        given:
        def bounds = withItems(1)
        def input = unreadableList(2)
        def log = new RefusalLogCapture()

        when:
        field.buildWith(input, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        field                || subject
        Field.VERSION_CONTEXT || 'version context'
        Field.MEDIA           || 'media'
        Field.SHARED          || 'shared'
        Field.TURN            || 'turn'
        Field.TOOLS           || 'offered tools'
    }
    private enum Field {
        VERSION_CONTEXT,
        MEDIA,
        SHARED,
        TURN,
        TOOLS

        void buildWith(List input, ConstructionBounds bounds) {
            switch (this) {
                case VERSION_CONTEXT:
                    generationBuilder([versionContext: input], ConstructionEntryPoint.CONFIGURED, bounds).build()
                    return
                case MEDIA:
                    generationBuilder([media: input], ConstructionEntryPoint.CONFIGURED, bounds).build()
                    return
                case SHARED:
                    generationBuilder([shared: input], ConstructionEntryPoint.CONFIGURED, bounds).build()
                    return
                case TURN:
                    generationBuilder([turn: input], ConstructionEntryPoint.CONFIGURED, bounds).build()
                    return
                case TOOLS:
                    boundedOfferedTools([tools: input, selection: ToolSelectionMode.SINGLE], bounds)
                    return
            }
            throw new AssertionError(this)
        }
    }
    private enum RequestFailure {
        TOOL_HASH,
        OUTPUT_TOKENS,
        EMBEDDING_DIMENSION,
        EMPTY_MEDIA,
        MEDIA_DIGEST,
        DUPLICATE_SEARCH_DOMAINS
    }
}
