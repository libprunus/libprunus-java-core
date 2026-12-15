package org.libprunus.ai.routing

import static org.libprunus.ai.clock.fixture.DurationBoundaries.FIRST_OVERFLOWING_DURATION
import static org.libprunus.ai.clock.fixture.DurationBoundaries.MAXIMUM_NANOSECOND_DURATION
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.AT_CAP
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.OVER_CAP
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder
import static org.libprunus.ai.routing.fixture.RoutingTestData.proxyTarget

import java.time.Duration
import org.libprunus.ai.identity.CacheDomain
import org.libprunus.ai.identity.CredentialSourceId
import org.libprunus.ai.identity.QuotaDomain
import org.libprunus.ai.identity.SendDomain
import spock.lang.Specification

class EndpointRegistrationSpec extends Specification {
    private static final int ORIGIN_UTF16_LIMIT = 2_048
    private static final int REGION_UTF16_LIMIT = 64
    private static final ProxyTarget PROXY = proxyTarget()
    private static final CredentialSourceId SOURCE = new CredentialSourceId('source-a')

    def "building a default registration retains its origin"() {
        given:
        def builder = endpointBuilder()

        when:
        def registration = builder.build()

        then:
        registration.origin() == URI.create('https://example.org')
    }

    def "registration preserves the configured #kind origin without credential or proxy fields"() {
        given:
        def origin = URI.create(address)
        def builder = endpointBuilder(origin: origin)

        when:
        def endpoint = builder.build()

        then:
        verifyAll {
            endpoint.origin() == origin
            endpoint.credentialSource().isEmpty()
            endpoint.proxy().isEmpty()
        }

        where:
        kind                    | address
        'external DNS'          | 'https://example.org'
        'non-root path'         | 'https://example.org/v1'
        'local DNS'             | 'https://localhost/'
        'absolute local DNS'    | 'https://LOCALHOST./'
        'IPv4 loopback HTTP'    | 'http://127.0.0.1:8080'
        'IPv6 loopback HTTP'    | 'http://[::1]'
        'private IPv4'          | 'https://10.0.0.1'
        'private IPv6'          | 'https://[fc00::1]'
        'IPv4 link-local'       | 'https://169.254.169.254'
        'IPv6 link-local'       | 'https://[fe80::1]'
        'documentation IPv4'    | 'https://192.0.2.7'
        'documentation IPv6'    | 'https://[2001:db8::7]'
        'public HTTP'           | 'http://example.com'
    }

    def "registration preserves routing facts with #scheme and proxy configured #withProxy"() {
        given:
        def origin = URI.create(scheme + '://example.com:65535')
        def target = destination()
        def region = 'R' * REGION_UTF16_LIMIT
        def send = new SendDomain('send-b')
        def quota = new QuotaDomain('quota-b')
        def cache = new CacheDomain('cache-b')
        def builder = endpointBuilder(
                origin: origin, destination: target, region: region,
                sendDomain: send, quotaDomain: quota, cacheDomain: cache,
                credentialSource: SOURCE,
                isolation: CacheIsolation.VERIFIED_PRIVATE, connectTimeout: MAXIMUM_NANOSECOND_DURATION)
        if (withProxy) {
            builder.proxy(PROXY)
        }

        when:
        def endpoint = builder.build()

        then:
        verifyAll {
            endpoint.destination() == target
            endpoint.origin() == origin
            endpoint.region() == region
            endpoint.sendDomain() == send
            endpoint.quotaDomain() == quota
            endpoint.cacheDomain() == cache
            endpoint.proxy() == expectedProxy
            endpoint.credentialSource() == Optional.of(SOURCE)
            endpoint.isolation() == CacheIsolation.VERIFIED_PRIVATE
            endpoint.connectTimeout() == MAXIMUM_NANOSECOND_DURATION
        }

        where:
        scheme  | withProxy || expectedProxy
        'https' | false     || Optional.empty()
        'https' | true      || Optional.of(PROXY)
        'http'  | false     || Optional.empty()
        'http'  | true      || Optional.of(PROXY)
    }

    def "registration retains credential selectors at the identifier limit"() {
        given:
        def text = AT_CAP.dropRight(1) + '~'
        def builder = endpointBuilder(credentialSource: new CredentialSourceId(text))

        when:
        def endpoint = builder.build()

        then:
        endpoint.credentialSource().orElseThrow().text() == text
    }

    def "registration retains an original region and uppercase scheme spelling exactly"() {
        given:
        def origin = URI.create('HTTPS://example.org/')
        def region = 'North-2'
        def builder = endpointBuilder(origin: origin, region: region)

        when:
        def endpoint = builder.build()

        then:
        endpoint.origin().toString() == 'HTTPS://example.org/'
        endpoint.region() == region
    }

    def "registration retains a syntactically valid origin at the origin length limit"() {
        given:
        def origin = scopedOrigin(ORIGIN_UTF16_LIMIT)
        def builder = endpointBuilder(origin: origin)

        when:
        def endpoint = builder.build()

        then:
        endpoint.origin() == origin
    }

    def "registration refuses an origin with #aspect"() {
        given:
        def builder = endpointBuilder([:], Set.of('origin'))
        EndpointRegistration registration = null

        when:
        registration = builder.origin(URI.create(address)).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        registration == null
        message == null || refusal.message == message

        where:
        aspect                 | address || message
        'relative URI'         | '/v1' || 'Invalid endpoint origin'
        'opaque URI'           | 'https:example.org' || 'Invalid endpoint origin'
        'unsupported scheme'   | 'ftp://example.org' || 'Unsupported endpoint origin scheme'
        'user info'            | 'https://operator@example.org' || 'Invalid endpoint origin'
        'query'                | 'https://example.org?view=wire' || 'Invalid endpoint origin'
        'fragment'             | 'https://example.org#wire' || 'Invalid endpoint origin'
        'encoded path control' | 'https://example.org/%0A' || 'Invalid endpoint origin'
        'malformed host'       | 'https://ex%0Aample.org' || 'Invalid endpoint origin'
        'unterminated IPv6 bracket' | 'https://[2001:db8::1' || null
        'invalid IPv6 hextet'  | 'https://[2001:dbx::1]' || null
        'IPv6 zone without an address' | 'https://[%25eth0]' || null
        'empty port'           | 'https://example.org:' || 'Invalid endpoint origin'
        'zero port'            | 'https://example.org:0' || 'Invalid endpoint origin'
        'port above 65535'     | 'https://example.org:65536' || 'Invalid endpoint origin'
        'bad numeric literal'  | 'https://4294967296' || 'Invalid endpoint address literal'
        'origin over cap'      | scopedOrigin(ORIGIN_UTF16_LIMIT + 1).toString() || 'Endpoint origin exceeds the length limit'
    }

    def "registration refuses #invalid with its own diagnostic"() {
        given:
        def builder = endpointBuilder(fields)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        invalid                 | fields || message
        'zero timeout'          | [connectTimeout: Duration.ZERO] || 'Connect timeout must be positive'
        'negative timeout'      | [connectTimeout: Duration.ofNanos(-1)] || 'Connect timeout must be positive'
        'overflowing timeout'   | [connectTimeout: FIRST_OVERFLOWING_DURATION] || 'Connect timeout exceeds the nanosecond range'
        'empty region'          | [region: ''] || 'Invalid region'
        'region over cap'       | [region: 'R' * (REGION_UTF16_LIMIT + 1)] || 'Invalid region'
    }

    def "the credential source identifier refuses the first unit over its default limit"() {
        when:
        new CredentialSourceId(OVER_CAP)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'
    }

    def "registration refuses an explicitly null proxy while populating the builder"() {
        given:
        def builder = endpointBuilder()

        when:
        builder.proxy(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Endpoint fields must be non-null'
    }

    def "registration reports missing #field"() {
        given:
        def builder = endpointBuilder([:], Set.of(field))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        field            || message
        'destination'    || 'Destination is required'
        'origin'         || 'Origin is required'
        'region'         || 'Region is required'
        'sendDomain'     || 'Send domain is required'
        'quotaDomain'    || 'Quota domain is required'
        'cacheDomain'    || 'Cache domain is required'
        'isolation'      || 'Cache isolation is required'
        'connectTimeout' || 'Connect timeout is required'
    }

    def "a spent registration builder refuses reuse before checking missing #field"() {
        given:
        def builder = failedRegistrationBuilder(field)

        when:
        builder.build()

        then:
        def reuse = thrown(IllegalStateException)
        reuse.message == 'The builder has already been used'

        where:
        field << ['destination', 'origin', 'region', 'sendDomain', 'quotaDomain',
                  'cacheDomain', 'isolation', 'connectTimeout']
    }

    def "a registration builder refuses reuse after a successful build"() {
        given:
        def builder = spentBuilder(endpointBuilder())

        when:
        builder.build()

        then:
        def reuse = thrown(IllegalStateException)
        reuse.message == 'The builder has already been used'
    }

    private static EndpointRegistration.Builder failedRegistrationBuilder(String field) {
        def builder = endpointBuilder([:], Set.of(field))
        try {
            builder.build()
        } catch (IllegalArgumentException expected) {
            return builder
        }
        throw new AssertionError('Incomplete endpoint registration was built')
    }

    private static URI scopedOrigin(int length) {
        def prefix = 'https://[::1%25'
        URI.create(prefix + ('s' * (length - prefix.length() - 1)) + ']')
    }
}
