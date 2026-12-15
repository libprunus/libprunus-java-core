package org.libprunus.ai.construction

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers

import java.time.Duration
import org.libprunus.ai.catalog.AdapterName
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.request.InstructionVersion
import org.libprunus.ai.request.VersionedText
import spock.lang.Specification

class ConstructionBoundsSpec extends Specification {

    private static final def ENTRY_COUNT = Validation.BoundRefusal.withMessage(Validation.DEFAULT, RefusalRule.LIMIT_EXCEEDED, 'Too many entries')
    private static final String UNICODE_IDENTIFIER_AT_CAP = '!' + ('R' * 252) + '~🪁'

    def "the construction profile exposes the published limits"() {
        given:
        def profile = PROFILE

        when:
        def bounds = [
            items: profile.items(),
            identifiers: profile.identifierLength(),
            closeTimeout: profile.publicationCloseTimeout(),
            candidates: profile.slotCandidates(),
            exclusiveLimits: profile.exclusiveLimits(),
            evidenceBytes: profile.exclusiveEvidenceBytes(),
            partitionBytes: profile.partitionBytes(),
            instructionVersionLength: profile.instructionVersionLength(),
            displayNameLength: profile.displayNameLength(),
            proxyHostLength: profile.proxyHostLength(),
            manifestUtf8Bytes: profile.manifestUtf8Bytes(),
            regionLength: profile.regionLength(),
            headerFieldBytes: profile.headerFieldBytes(),
            usageLexemeLength: profile.usageLexemeLength(),
            snapshotBytes: profile.batchSnapshotBytes(),
            cancellationRegistrations: profile.cancellationRegistrations()
        ]

        then:
        verifyAll {
            bounds.items == 1_024
            bounds.manifestUtf8Bytes == 33_554_432
            bounds.identifiers == 256
            bounds.closeTimeout == Duration.ofSeconds(10)
            bounds.candidates == 1024
            bounds.exclusiveLimits == 1024
            bounds.evidenceBytes == 16384
            bounds.partitionBytes == 1024
            bounds.instructionVersionLength == 1024
            bounds.displayNameLength == bounds.instructionVersionLength
            bounds.proxyHostLength == 255
            bounds.regionLength == 64
            bounds.headerFieldBytes == 32_768
            bounds.usageLexemeLength == 256
            bounds.snapshotBytes == 4 * 1024 * 1024
            bounds.cancellationRegistrations == 1024
        }
    }

    def "the identifier guard accepts exactly 256 UTF-16 units"() {
        given:
        def bounds = unrestrictedIdentifiers()

        when:
        bounds.requireIdentifierText(UNICODE_IDENTIFIER_AT_CAP, 'adapter name')

        then:
        noExceptionThrown()
    }

    def "the default identity alphabet refuses the same identifier at the UTF-16 cap"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new AdapterName(UNICODE_IDENTIFIER_AT_CAP)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Registered identifier must use visible ASCII'
        log.assertRefusal(RefusalRule.INVALID_SYNTAX.label(), 'adapter name', UNICODE_IDENTIFIER_AT_CAP)

        cleanup:
        log?.close()
    }

    def "the identifier guard refuses the first unit above the default cap"() {
        given:
        def identifier = '!' + ('R' * 253) + '~🪁'

        when:
        PROFILE.requireIdentifierText(identifier, 'adapter name')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'
    }

    def "refuses a missing identifier alphabet at the profile setter"() {
        given:
        def builder = ConstructionBounds.builder()
        def log = new RefusalLogCapture()

        when:
        builder.identifierAlphabet(null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Identifier alphabet is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'identifier alphabet')

        cleanup:
        log?.close()
    }

    def "the usage lexeme setter refuses #limit and retains the previous positive bound"() {
        given:
        def builder = ConstructionBounds.builder().usageLexemeLength(17)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.usageLexemeLength(limit)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Usage lexeme length must be positive'
            builder.@usageLexemeLength == 17
            log.assertRefusal(RefusalRule.POSITIVE.label(), 'usage lexeme length')
        }

        cleanup:
        log?.close()

        where:
        limit << [0, -1]
    }

    def "the explicit item count accepts #size at or below the cap without a refusal"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        ConstructionBounds.requireItemCount(size, 'entries', 2, ENTRY_COUNT)

        then:
        noExceptionThrown()
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        size << [0, 2]
    }

    def "the explicit item count refuses the first excess with the caller diagnostic"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        ConstructionBounds.requireItemCount(3, 'entries', 2, ENTRY_COUNT)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Too many entries'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'entries')

        cleanup:
        log?.close()
    }

    def "a single text value retains the last representable UTF-16 unit"() {
        given:
        def version = new InstructionVersion('guide/1')
        def text = 'r'.repeat(33_554_432)

        when:
        def value = new VersionedText(version, text)

        then:
        boolean textMatches = value.text() == text
        textMatches
    }

    def "a single text value refuses the first UTF-16 unit beyond representation"() {
        given:
        def version = new InstructionVersion('guide/1')
        def text = 'r'.repeat(33_554_433)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new VersionedText(version, text)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Text exceeds the UTF-16 length limit'
        log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'text')

        cleanup:
        log?.close()
    }

    def "the manifest byte allowance rejects the nonpositive value #size"() {
        given:
        def builder = ConstructionBounds.builder().manifestUtf8Bytes(size)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Manifest utf8 bytes must be positive'
        log.assertRefusal(RefusalRule.POSITIVE.label(), 'manifest utf8 bytes')

        cleanup:
        log?.close()

        where:
        size << [0, -1]
    }

    def "building a profile retains its #selection limits and preserves the defaults"() {
        given:
        def previous = independentlyBoundProfile()
        def builder = ConstructionBounds.builder().items(items).partitionBytes(partitionBytes)

        when:
        def profile = builder.build()

        then:
        verifyAll {
            profile.items() == items
            profile.partitionBytes() == partitionBytes
            previous.items() == 2
            previous.partitionBytes() == 8
            PROFILE.items() == 1_024
            PROFILE.partitionBytes() == 1_024
            profile.publicationCloseTimeout() == Duration.ofSeconds(10)
        }

        where:
        selection | items | partitionBytes
        'lowered' | 2     | 8
        'raised'  | 1_025 | 2_048
    }

    def "a proxy host bound of #limit is refused as nonpositive"() {
        given:
        def builder = ConstructionBounds.builder().proxyHostLength(limit)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Proxy host length must be positive'
            log.assertRefusal(RefusalRule.POSITIVE.label(), 'proxy host length')
        }

        cleanup:
        log?.close()

        where:
        limit << [0, -1]
    }

    def "configured construction bounds refuse #field with value #value"() {
        given:
        def builder = ConstructionBounds.builder()
        field.set(builder, value)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            log.assertRefusal(rule.label(), subject)
        }

        cleanup:
        log?.close()

        where:
        field                            | value                                 || rule                        | subject                      | message
        Field.ITEMS                     | 0                                     || RefusalRule.POSITIVE         | 'items'                      | 'Items must be positive'
        Field.SLOT_CANDIDATES            | -1                                    || RefusalRule.POSITIVE         | 'slot candidates'            | 'Slot candidates must be positive'
        Field.EXCLUSIVE_LIMITS           | 0                                     || RefusalRule.POSITIVE         | 'exclusive limits'           | 'Exclusive limits must be positive'
        Field.EXCLUSIVE_EVIDENCE_BYTES   | -1                                    || RefusalRule.POSITIVE         | 'exclusive evidence bytes'   | 'Exclusive evidence bytes must be positive'
        Field.PARTITION_BYTES            | 0                                     || RefusalRule.POSITIVE         | 'partition bytes'            | 'Partition bytes must be positive'
        Field.IDENTIFIER_LENGTH          | -1                                    || RefusalRule.POSITIVE         | 'identifier length'          | 'Identifier length must be positive'
        Field.INSTRUCTION_VERSION_LENGTH | 0                                     || RefusalRule.POSITIVE         | 'instruction version length' | 'Instruction version length must be positive'
        Field.DISPLAY_NAME_LENGTH        | -1                                    || RefusalRule.POSITIVE         | 'display name length'        | 'Display name length must be positive'
        Field.REGION_LENGTH             | 0                                     || RefusalRule.POSITIVE         | 'region length'             | 'Region length must be positive'
        Field.REGION_LENGTH             | -1                                    || RefusalRule.POSITIVE         | 'region length'             | 'Region length must be positive'
        Field.HEADER_FIELD_BYTES        | 0                                     || RefusalRule.POSITIVE         | 'header field bytes'        | 'Header field bytes must be positive'
        Field.HEADER_FIELD_BYTES        | -1                                    || RefusalRule.POSITIVE         | 'header field bytes'        | 'Header field bytes must be positive'
        Field.PUBLICATION_CLOSE_TIMEOUT  | null                                  || RefusalRule.REQUIRED         | 'publication close timeout'  | 'Publication close timeout is required'
        Field.PUBLICATION_CLOSE_TIMEOUT  | Duration.ZERO                         || RefusalRule.POSITIVE         | 'publication close timeout'  | 'Publication close timeout must be positive'
        Field.PUBLICATION_CLOSE_TIMEOUT  | Duration.ofNanos(-1)                  || RefusalRule.POSITIVE         | 'publication close timeout'  | 'Publication close timeout must be positive'
        Field.PUBLICATION_CLOSE_TIMEOUT  | Duration.ofNanos(Long.MAX_VALUE).plusNanos(1) || RefusalRule.NANOSECOND_RANGE | 'publication close timeout' | 'Publication close timeout exceeds the nanosecond range'
    }

    private static ConstructionBounds independentlyBoundProfile() {
        ConstructionBounds.builder().items(2).partitionBytes(8).build()
    }

    private enum Field {
        ITEMS, SLOT_CANDIDATES, EXCLUSIVE_LIMITS, EXCLUSIVE_EVIDENCE_BYTES, PARTITION_BYTES, IDENTIFIER_LENGTH,
        INSTRUCTION_VERSION_LENGTH, DISPLAY_NAME_LENGTH, REGION_LENGTH, HEADER_FIELD_BYTES, PUBLICATION_CLOSE_TIMEOUT

        void set(ConstructionBounds.Builder builder, Object value) {
            switch (this) {
                case ITEMS:
                    builder.items(value)
                    return
                case SLOT_CANDIDATES:
                    builder.slotCandidates(value)
                    return
                case EXCLUSIVE_LIMITS:
                    builder.exclusiveLimits(value)
                    return
                case EXCLUSIVE_EVIDENCE_BYTES:
                    builder.exclusiveEvidenceBytes(value)
                    return
                case PARTITION_BYTES:
                    builder.partitionBytes(value)
                    return
                case IDENTIFIER_LENGTH:
                    builder.identifierLength(value)
                    return
                case INSTRUCTION_VERSION_LENGTH:
                    builder.instructionVersionLength(value)
                    return
                case DISPLAY_NAME_LENGTH:
                    builder.displayNameLength(value)
                    return
                case REGION_LENGTH:
                    builder.regionLength(value)
                    return
                case HEADER_FIELD_BYTES:
                    builder.headerFieldBytes(value)
                    return
                case PUBLICATION_CLOSE_TIMEOUT:
                    builder.publicationCloseTimeout(value)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
