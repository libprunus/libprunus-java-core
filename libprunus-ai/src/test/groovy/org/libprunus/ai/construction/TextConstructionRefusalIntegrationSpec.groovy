package org.libprunus.ai.construction

import static org.libprunus.ai.catalog.fixture.CatalogTestData.completeRegistrationBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withInstructionAndDisplayLengths
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withRegionLength
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder

import org.libprunus.ai.catalog.AdapterName
import org.libprunus.ai.catalog.ProtocolBlockPosition
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.Answer
import org.libprunus.ai.outcome.CitationTitle
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.NamedValue
import org.libprunus.ai.request.VersionedText
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class TextConstructionRefusalIntegrationSpec extends Specification {
    private static final String DEFAULT_LOGGER = RuleRefusal.name
    private static final String OUTCOME_LOGGER = CitationTitle.packageName

    def "absent #subject reports the originating outcome field on the outcome channel"() {
        given:
        def log = new RefusalLogCapture()

        when:
        switch (field) {
            case OutcomeField.CITATION_TITLE -> new CitationTitle(null)
            case OutcomeField.ANSWER_TEXT -> new Answer.Text(null)
        }

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            log.assertRefusal(RefusalRule.REQUIRED.label(), subject)
            log.events.first().loggerName == OUTCOME_LOGGER
        }

        cleanup:
        log?.close()

        where:
        field                       | subject          || message
        OutcomeField.CITATION_TITLE | 'citation title' || 'Citation title is required'
        OutcomeField.ANSWER_TEXT     | 'answer text'    || 'Answer text is required'
    }

    def "#entry refuses a lone surrogate at construction and logs its owning subject"() {
        given:
        def log = new RefusalLogCapture()

        when:
        entry.construct(UNPAIRED_HIGH_SURROGATE, PROFILE)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == diagnostic
            log.assertRefusal(RefusalRule.UNPAIRED_SURROGATE.label(), subject, UNPAIRED_HIGH_SURROGATE)
            log.events.first().loggerName == loggerName
        }

        cleanup:
        log?.close()

        where:
        entry                     || diagnostic                                           | subject                | loggerName
        Entry.REQUEST_TEXT        || 'Text contains an unpaired surrogate'                 | 'text'                 | DEFAULT_LOGGER
        Entry.CITATION_TITLE       || 'Citation title contains an unpaired surrogate'        | 'citation title'       | OUTCOME_LOGGER
        Entry.VERSIONED_TEXT      || 'Text contains an unpaired surrogate'                 | 'text'                 | DEFAULT_LOGGER
        Entry.PROTOCOL_BLOCK_PATH || 'Protocol block path contains an unpaired surrogate'  | 'protocol block path'  | DEFAULT_LOGGER
        Entry.INSTRUCTION_VERSION || 'Instruction version contains an unpaired surrogate'  | 'instruction version'  | DEFAULT_LOGGER
        Entry.DISPLAY_NAME        || 'Display name contains an unpaired surrogate'          | 'display name'         | DEFAULT_LOGGER
    }

    def "#entry refuses oversized malformed text with the UTF-16 length refusal rule"() {
        given:
        def bounds = withInstructionAndDisplayLengths(1, 1)
        def log = new RefusalLogCapture()

        when:
        entry.construct('x'.repeat(limit) + UNPAIRED_HIGH_SURROGATE, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == diagnostic
            log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), subject, UNPAIRED_HIGH_SURROGATE)
            log.events.first().loggerName == loggerName
        }

        cleanup:
        log?.close()

        where:
        entry                     | limit              || diagnostic                                           | subject               | loggerName
        Entry.REQUEST_TEXT        | Bytes.MAXIMUM_SIZE || 'Text exceeds the UTF-16 length limit'               | 'text'                | DEFAULT_LOGGER
        Entry.CITATION_TITLE       | Bytes.MAXIMUM_SIZE || 'Citation title exceeds the UTF-16 length limit'     | 'citation title'      | OUTCOME_LOGGER
        Entry.VERSIONED_TEXT      | Bytes.MAXIMUM_SIZE || 'Text exceeds the UTF-16 length limit'               | 'text'                | DEFAULT_LOGGER
        Entry.PROTOCOL_BLOCK_PATH | Bytes.MAXIMUM_SIZE || 'Protocol block path exceeds the UTF-16 length limit' | 'protocol block path' | DEFAULT_LOGGER
        Entry.INSTRUCTION_VERSION | 1                  || 'Instruction version length is out of range'        | 'instruction version'| DEFAULT_LOGGER
        Entry.DISPLAY_NAME        | 1                  || 'Display name exceeds the UTF-16 length limit'       | 'display name'        | DEFAULT_LOGGER
        Entry.IDENTIFIER          | 256                || 'Invalid registered identifier'                     | 'adapter name'        | DEFAULT_LOGGER
        Entry.ENDPOINT_REGION     | 1                  || 'Invalid region'             | 'region'     | DEFAULT_LOGGER
    }

    def "#entry checks well-formedness when the malformed input fits its UTF-16 limit"() {
        given:
        def bounds = withInstructionAndDisplayLengths(1, 1)
        def log = new RefusalLogCapture()

        when:
        entry.construct(UNPAIRED_HIGH_SURROGATE, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            log.assertRefusal(rule.label(), subject, UNPAIRED_HIGH_SURROGATE)
            log.events.first().loggerName == DEFAULT_LOGGER
        }

        cleanup:
        log?.close()

        where:
        entry                 || message                         | subject | rule
        Entry.IDENTIFIER      || 'Invalid registered identifier' | 'adapter name' | RefusalRule.NONEMPTY_WELL_FORMED_TEXT
        Entry.ENDPOINT_REGION || 'Invalid region'                | 'region' | RefusalRule.INVALID_SYNTAX
    }

    private enum OutcomeField {
        CITATION_TITLE, ANSWER_TEXT
    }

    private enum Entry {
        REQUEST_TEXT, CITATION_TITLE, VERSIONED_TEXT, PROTOCOL_BLOCK_PATH, INSTRUCTION_VERSION, DISPLAY_NAME,
        IDENTIFIER, ENDPOINT_REGION

        void construct(String text, ConstructionBounds bounds) {
            switch (this) {
                case REQUEST_TEXT:
                    new NamedValue(text, new JsonString('sample'))
                    return
                case CITATION_TITLE:
                    new CitationTitle(text)
                    return
                case VERSIONED_TEXT:
                    new VersionedText(new InstructionVersion('draft-1'), text)
                    return
                case PROTOCOL_BLOCK_PATH:
                    new ProtocolBlockPosition(new ProtocolId('blocks-v1'), text)
                    return
                case INSTRUCTION_VERSION:
                    new InstructionVersion(text, bounds)
                    return
                case DISPLAY_NAME:
                    completeRegistrationBuilder(identity('survey', 'draft'), 1, ConstructionEntryPoint.CONFIGURED, bounds)
                        .displayName(text).build()
                    return
                case IDENTIFIER:
                    new AdapterName(text)
                    return
                case ENDPOINT_REGION:
                    endpointBuilder([region: text], Set.of(),
                        EndpointRegistration.builder(withRegionLength(1))).build()
                    return
            }
            throw new AssertionError(this)
        }
    }
}
