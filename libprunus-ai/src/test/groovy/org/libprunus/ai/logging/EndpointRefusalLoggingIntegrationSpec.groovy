package org.libprunus.ai.logging

import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder

import java.net.URI
import org.libprunus.ai.identity.CredentialSourceId
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class EndpointRefusalLoggingIntegrationSpec extends Specification {
    def "missing endpoint #field logs one required-field refusal"() {
        given:
        def builder = endpointBuilder([:], Set.of(field))
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        field            || message                       | subject
        'destination'    || 'Destination is required'     | 'destination'
        'origin'         || 'Origin is required'          | 'origin'
        'region'         || 'Region is required'          | 'region'
        'sendDomain'     || 'Send domain is required'      | 'send domain'
        'quotaDomain'    || 'Quota domain is required'     | 'quota domain'
        'cacheDomain'    || 'Cache domain is required'     | 'cache domain'
        'isolation'      || 'Cache isolation is required' | 'cache isolation'
        'connectTimeout' || 'Connect timeout is required'  | 'connect timeout'
    }

    def "endpoint #scenario emits one refusal without echoing input"() {
        given:
        def builder = endpointBuilder(fields)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule, subject)
        for (String probe : expectedProbes) {
            log.assertProbeAbsent(probe)
        }

        cleanup:
        log?.close()

        where:
        scenario               | fields                                                                                     || message                                                      | rule                                           | subject | expectedProbes
        'origin size'          | [origin: URI.create('https://example.org/' + PROBE + 'x' * 2_048)]                          || 'Endpoint origin exceeds the length limit'                  | RefusalRule.UTF16_LENGTH_LIMIT.label()                                 | 'endpoint origin' | [PROBE]
        'unsupported scheme'  | [origin: URI.create('ftp://example.org')]                                                  || 'Unsupported endpoint origin scheme'                       | RefusalRule.SCHEME.label()                                       | 'endpoint origin' | []
        'address literal'     | [origin: URI.create('https://4294967296')]                                                 || 'Invalid endpoint address literal'                          | RefusalRule.LITERAL_SYNTAX.label()                               | 'endpoint origin' | []
        'empty region'        | [region: '']                                                                              || 'Invalid region'                                   | RefusalRule.INVALID_SYNTAX.label() | 'region' | []
        'long region'         | [region: PROBE + 'x' * 65]                                                                 || 'Invalid region'                     | RefusalRule.UTF16_LENGTH_LIMIT.label() | 'region' | [PROBE]
        'malformed region'    | [region: PROBE + String.valueOf((char) 0xD800)]                                             || 'Invalid region'                                   | RefusalRule.INVALID_SYNTAX.label() | 'region' | [PROBE]
        'overflowing timeout' | [connectTimeout: FIRST_OVERFLOWING_DURATION]                                               || 'Connect timeout exceeds the nanosecond range'               | RefusalRule.NANOSECOND_RANGE.label()                             | 'connect timeout' | []
    }

    def "explicit null endpoint #field is refused by its setter"() {
        given:
        def builder = endpointBuilder()
        def log = new RefusalLogCapture()

        when:
        field.set(builder)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Endpoint fields must be non-null'
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        field                 || subject
        RequiredField.DESTINATION         || 'destination'
        RequiredField.ORIGIN              || 'origin'
        RequiredField.REGION              || 'region'
        RequiredField.SEND_DOMAIN          || 'send domain'
        RequiredField.QUOTA_DOMAIN         || 'quota domain'
        RequiredField.CACHE_DOMAIN         || 'cache domain'
        RequiredField.PROXY               || 'proxy'
        RequiredField.CREDENTIAL_SOURCE    || 'credential source'
        RequiredField.ISOLATION           || 'cache isolation'
        RequiredField.CONNECT_TIMEOUT      || 'connect timeout'
    }

    def "an oversized credential source identifier is logged without echoing its text"() {
        given:
        def log = new RefusalLogCapture()
        def text = PROBE + 'x' * 256

        when:
        new CredentialSourceId(text)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'
        log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'credential source id', PROBE)

        cleanup:
        log?.close()
    }

    def "an invalid endpoint limit is logged at its setter"() {
        given:
        def log = new RefusalLogCapture()
        def builder = endpointBuilder()

        when:
        builder.originLength(0)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Endpoint origin length must be positive'
        log.assertRefusal(RefusalRule.POSITIVE.label(), 'endpoint origin length')

        cleanup:
        log?.close()
    }
    private enum RequiredField {
        DESTINATION, ORIGIN, REGION, SEND_DOMAIN, QUOTA_DOMAIN, CACHE_DOMAIN, PROXY, CREDENTIAL_SOURCE, ISOLATION, CONNECT_TIMEOUT

        void set(def builder) {
            switch (this) {
                case DESTINATION:
                    builder.destination(null)
                    return
                case ORIGIN:
                    builder.origin(null)
                    return
                case REGION:
                    builder.region(null)
                    return
                case SEND_DOMAIN:
                    builder.sendDomain(null)
                    return
                case QUOTA_DOMAIN:
                    builder.quotaDomain(null)
                    return
                case CACHE_DOMAIN:
                    builder.cacheDomain(null)
                    return
                case PROXY:
                    builder.proxy(null)
                    return
                case CREDENTIAL_SOURCE:
                    builder.credentialSource(null)
                    return
                case ISOLATION:
                    builder.isolation(null)
                    return
                case CONNECT_TIMEOUT:
                    builder.connectTimeout(null)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
