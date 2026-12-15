package org.libprunus.ai.routing

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withRegionLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class EndpointRegistrationBoundsIntegrationSpec extends Specification {
    private static final int ORIGIN_DEFAULT = 2_048
    private static final int REGION_DEFAULT = 64

    def "the #profile endpoint accepts its exact origin and region limits"() {
        given:
        def origin = originWithLength(originSize)
        def region = PROBE + 'r' * (regionSize - PROBE.length())
        def builder = configured(profile, origin, region)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def endpoint = builder.build()

        then:
        verifyAll {
            endpoint.origin() == origin
            endpoint.region() == region
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        profile         || originSize         | regionSize
        Profile.DEFAULT || ORIGIN_DEFAULT     | REGION_DEFAULT
        Profile.LOWERED || 96                 | 32
        Profile.RAISED  || ORIGIN_DEFAULT + 1 | REGION_DEFAULT
    }

    def "the #profile endpoint refuses the first UTF-16 unit beyond its #subject limit"() {
        given:
        def origin = originWithLength(originSize)
        def region = PROBE + 'r' * (regionSize - PROBE.length())
        def builder = configured(profile, origin, region)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        profile         | originSize         | regionSize         || subject           | message                                   | rule
        Profile.DEFAULT | ORIGIN_DEFAULT + 1 | 24                 || 'endpoint origin' | 'Endpoint origin exceeds the length limit' | RefusalRule.UTF16_LENGTH_LIMIT
        Profile.LOWERED | 97                 | 24                 || 'endpoint origin' | 'Endpoint origin exceeds the length limit' | RefusalRule.UTF16_LENGTH_LIMIT
        Profile.RAISED  | ORIGIN_DEFAULT + 2 | 24                 || 'endpoint origin' | 'Endpoint origin exceeds the length limit' | RefusalRule.UTF16_LENGTH_LIMIT
        Profile.DEFAULT | 64                 | REGION_DEFAULT + 1 || 'region'          | 'Invalid region'                 | RefusalRule.UTF16_LENGTH_LIMIT
        Profile.LOWERED | 64                 | 33                 || 'region'          | 'Invalid region'                 | RefusalRule.UTF16_LENGTH_LIMIT
        Profile.RAISED  | 64                 | REGION_DEFAULT + 1 || 'region'          | 'Invalid region'                 | RefusalRule.UTF16_LENGTH_LIMIT
    }

    def "the origin length refuses #length and logs the field"() {
        given:
        def builder = endpointBuilder()
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.originLength(length)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Endpoint origin length must be positive'
        log.assertRefusal(RefusalRule.POSITIVE.label(), 'endpoint origin length')

        cleanup:
        log?.close()

        where:
        length << [-1, 0]
    }

    private static EndpointRegistration.Builder configured(Profile profile, URI origin, String region) {
        def fields = [origin: origin, region: region]
        switch (profile) {
            case Profile.DEFAULT -> endpointBuilder(fields)
            case Profile.LOWERED -> endpointBuilder(fields, Set.of(),
                EndpointRegistration.builder(withRegionLength(32))).originLength(96)
            case Profile.RAISED -> endpointBuilder(fields, Set.of(),
                EndpointRegistration.builder(withRegionLength(REGION_DEFAULT + 1)))
                    .originLength(ORIGIN_DEFAULT + 1)
        }
    }

    private static URI originWithLength(int length) {
        def prefix = 'https://example.org:'
        def port = '443'
        URI.create(prefix + '0' * (length - prefix.length() - port.length()) + port)
    }

    private enum Profile {
        DEFAULT, LOWERED, RAISED
    }
}
