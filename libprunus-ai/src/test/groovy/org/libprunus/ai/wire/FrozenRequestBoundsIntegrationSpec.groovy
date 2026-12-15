package org.libprunus.ai.wire

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withHeaderFieldBytes
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.wire.fixture.WireTestData.bytes
import static org.libprunus.ai.wire.fixture.WireTestData.frozenRequest
import static org.libprunus.ai.wire.fixture.WireTestData.header

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class FrozenRequestBoundsIntegrationSpec extends Specification {
    private static final int TARGET_DEFAULT = 8_192
    private static final int HEADERS_DEFAULT = 32_768
    private static final int FIELD_OVERHEAD = 'X: \r\n'.length()

    def "#entry refuses missing #subject"() {
        given:
        def body = bytes('')
        def log = new RefusalLogCapture()

        when:
        def request = switch (entry) {
            case MissingInput.CONSTRUCTOR_HEADERS -> new FrozenRequest(HttpMethod.POST, '/', null, body)
            case MissingInput.BUILDER_HEADERS -> FrozenRequest.builder(PROFILE).method(HttpMethod.POST).path('/').body(body).build()
            case MissingInput.CONSTRUCTOR_TARGET -> new FrozenRequest(HttpMethod.POST, null, [], body)
            case MissingInput.BUILDER_TARGET -> FrozenRequest.builder(PROFILE).method(HttpMethod.POST).headers([]).body(body).build()
        }

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message

            log.assertRefusal(RefusalRule.REQUIRED.label(), subject)
            log.events.first().loggerName == FrozenRequest.packageName
        }

        cleanup:
        log?.close()

        where:
        entry                            | subject           || message
        MissingInput.CONSTRUCTOR_HEADERS | 'request headers' || 'Request headers are required'
        MissingInput.BUILDER_HEADERS     | 'request headers' || 'Request headers are required'
        MissingInput.CONSTRUCTOR_TARGET  | 'request target'  || 'Request target is required'
        MissingInput.BUILDER_TARGET      | 'request target'  || 'Request target is required'
    }

    def "the #profile target and header byte limits accept their exact boundary"() {
        given:
        def target = '/' + 'q' * (targetBytes - 1)
        def headers = [header('X', 'h' * (headerBytes - FIELD_OVERHEAD))]
        def builder = requestBuilder(profile).path(target).headers(headers)
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def request = builder.build()

        then:
        verifyAll {
            boolean pathMatches = request.path() == target
            boolean headersMatch = request.headers() == headers
            pathMatches
            headersMatch
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        profile         || targetBytes        | headerBytes
        Profile.DEFAULT || TARGET_DEFAULT    | HEADERS_DEFAULT
        Profile.LOWERED || 48                | 96
        Profile.RAISED  || TARGET_DEFAULT + 1 | HEADERS_DEFAULT + 1
    }

    def "the constructor retains a #profile header field at the default block budget"() {
        given:
        def field = boundedHeader(profile.bounds, HEADERS_DEFAULT)
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def request = frozenRequest(headers: [field])

        then:
        boolean headersMatch = request.headers() == [field]
        headersMatch
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        profile << FieldProfile.values().toList()
    }

    def "the constructor refuses a #profile field #excessBytes framed bytes over its default block budget"() {
        given:
        def field = boundedHeader(profile.bounds, HEADERS_DEFAULT + excessBytes)
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def request = frozenRequest(headers: [field])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Header block exceeds the byte limit'

        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'header block bytes', PROBE)

        cleanup:
        log?.close()

        where:
        profile              | excessBytes
        FieldProfile.DEFAULT | 1
        FieldProfile.LOWERED | 1
        FieldProfile.RAISED  | 1
        FieldProfile.RAISED  | FIELD_OVERHEAD + 1
    }

    def "the builder retains a #profile field at its #blockBytes byte block budget"() {
        given:
        def field = boundedHeader(profile.bounds, blockBytes)
        def builder = requestBuilder(Profile.DEFAULT, profile.bounds).headerBytes(blockBytes).path('/').headers([field])
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def request = builder.build()

        then:
        boolean headersMatch = request.headers() == [field]
        headersMatch
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        profile << FieldProfile.values().toList()
        blockBytes = profile.builderBlockBytes
    }

    def "the builder refuses a #profile field #excessBytes framed bytes over its #blockBytes byte block budget"() {
        given:
        def field = boundedHeader(profile.bounds, blockBytes + excessBytes)
        def builder = requestBuilder(Profile.DEFAULT, profile.bounds).headerBytes(blockBytes).path('/').headers([field])
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        def request = builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Header block exceeds the byte limit'

        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'header block bytes', PROBE)

        cleanup:
        log?.close()

        where:
        profile              | blockBytes                | excessBytes
        FieldProfile.DEFAULT | profile.builderBlockBytes | 1
        FieldProfile.LOWERED | profile.builderBlockBytes | 1
        FieldProfile.RAISED  | profile.builderBlockBytes | 1
        FieldProfile.DEFAULT | HEADERS_DEFAULT - 1       | FIELD_OVERHEAD + 1
        FieldProfile.LOWERED | HEADERS_DEFAULT - 5       | FIELD_OVERHEAD + 1
        FieldProfile.RAISED  | HEADERS_DEFAULT           | FIELD_OVERHEAD + 1
    }

    def "the #profile profile refuses the first byte beyond its #subject limit"() {
        given:
        def target = '/' + PROBE + 'q' * (targetBytes - 1 - PROBE.length())
        def headers = [header('X', PROBE + 'h' * (headerBytes - FIELD_OVERHEAD - PROBE.length()))]
        def builder = requestBuilder(profile).path(target).headers(headers)
        def log = new RefusalLogCapture(FrozenRequest.packageName)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        profile         | targetBytes        | headerBytes         || subject              | message
        Profile.DEFAULT | TARGET_DEFAULT + 1 | 32                  || 'request target'     | 'Request target exceeds the byte limit'
        Profile.LOWERED | 49                 | 32                  || 'request target'     | 'Request target exceeds the byte limit'
        Profile.RAISED  | TARGET_DEFAULT + 2 | 32                  || 'request target'     | 'Request target exceeds the byte limit'
        Profile.DEFAULT | 32                 | HEADERS_DEFAULT + 1 || 'header block bytes' | 'Header block exceeds the byte limit'
        Profile.LOWERED | 32                 | 97                  || 'header block bytes' | 'Header block exceeds the byte limit'
        Profile.RAISED  | 32                 | HEADERS_DEFAULT + 2 || 'header block bytes' | 'Header block exceeds the byte limit'
    }

    def "#field refuses a non-positive limit at its setter and logs the field"() {
        given:
        def builder = requestBuilder(Profile.DEFAULT)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        field.set(builder, limit)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.POSITIVE.label(), subject)

        cleanup:
        log?.close()

        where:
        field         | limit || subject              | message
        LimitField.TARGET_BYTES | 0     || 'request target bytes' | 'Request target bytes must be positive'
        LimitField.TARGET_BYTES | -1    || 'request target bytes' | 'Request target bytes must be positive'
        LimitField.HEADER_BYTES | 0     || 'header block bytes'   | 'Header block bytes must be positive'
        LimitField.HEADER_BYTES | -1    || 'header block bytes'   | 'Header block bytes must be positive'
    }

    private static Header boundedHeader(ConstructionBounds bounds, int framedBytes) {
        def value = PROBE + 's'.repeat(framedBytes - FIELD_OVERHEAD - PROBE.length())
        Header.builder(bounds).name('X').value(value).build()
    }

    private static FrozenRequest.Builder requestBuilder(Profile profile, ConstructionBounds bounds = PROFILE) {
        def builder = FrozenRequest.builder(bounds).method(HttpMethod.POST).body(bytes(''))
        switch (profile) {
            case Profile.DEFAULT -> builder
            case Profile.LOWERED -> builder.targetBytes(48).headerBytes(96)
            case Profile.RAISED -> builder.targetBytes(TARGET_DEFAULT + 1).headerBytes(HEADERS_DEFAULT + 1)
        }
    }

    private enum Profile {
        DEFAULT, LOWERED, RAISED
    }

    private enum MissingInput {
        CONSTRUCTOR_HEADERS, BUILDER_HEADERS, CONSTRUCTOR_TARGET, BUILDER_TARGET
    }

    private enum FieldProfile {
        DEFAULT(PROFILE, HEADERS_DEFAULT),
        LOWERED(withHeaderFieldBytes(32_764), HEADERS_DEFAULT - 1),
        RAISED(withHeaderFieldBytes(32_769), HEADERS_DEFAULT + FIELD_OVERHEAD)

        final ConstructionBounds bounds
        final int builderBlockBytes

        FieldProfile(ConstructionBounds bounds, int builderBlockBytes) {
            this.bounds = bounds
            this.builderBlockBytes = builderBlockBytes
        }
    }

    private enum LimitField {
        TARGET_BYTES, HEADER_BYTES

        void set(FrozenRequest.Builder builder, Object value) {
            switch (this) {
                case TARGET_BYTES:
                    builder.targetBytes(value)
                    return
                case HEADER_BYTES:
                    builder.headerBytes(value)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
