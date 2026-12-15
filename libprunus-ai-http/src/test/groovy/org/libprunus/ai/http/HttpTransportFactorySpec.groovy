package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget

import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient
import org.apache.hc.core5.http.HttpRequest
import org.libprunus.ai.admission.LargeResponsePermits
import org.libprunus.ai.http.fixture.HttpRefusalEvents
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.protocol.ProtocolTransportFactory
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class HttpTransportFactorySpec extends Specification {

    def "the production service descriptor loads the HTTP provider with pinned client and core artifacts"() {
        given:
        def services = ServiceLoader.load(ProtocolTransportFactory).stream().toList()

        when:
        def provider = services.find { it.type() == HttpTransportFactory }.get()
        def artifact = provider.artifact()

        then:
        verifyAll {
            services.count { it.type() == HttpTransportFactory } == 1
            provider instanceof HttpTransportFactory
            artifact.name().value() == 'libprunus-ai-http'
            new HttpTransportFactory().artifact().is(artifact)
            CloseableHttpAsyncClient.protectionDomain.codeSource.location.path.endsWith('/httpclient5-5.6.5.jar')
            HttpRequest.protectionDomain.codeSource.location.path.endsWith('/httpcore5-5.4.4.jar')
        }
    }

    def "HTTP assembly preserves one safe diagnostic and closes its inputs for #scenario"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) {
            thresholdBytes() >> {
                if (threshold == null) {
                    throw new IllegalStateException('dependency-canary')
                }
                threshold
            }
        }
        def endpoint = data.endpoint([:])
        def endpoints = scenario == 'duplicate destinations' ? [endpoint, endpoint] :
            scenario == 'unverified exclusive endpoint' ? [exclusiveEndpoint(data)] : [endpoint]
        def configuration = data.configuration(endpoints: endpoints, permits: permits).build()
        def log = new HttpRefusalEvents()

        when:
        def sender = HttpTransportTestData.factory().open(configuration)

        then:
        def failure = thrown(IllegalArgumentException)
        data.peer.drain()
        0 * permits.acquire(_, _)
        verifyAll {
            failure.message == message
            failure.cause == null
            log.assertSingle(rule, subject)
            data.time.isShutdown()
            data.peer.requests.isEmpty()
        }

        cleanup:
        try {
            closeWithinBudget(sender)
        } finally {
            try {
                log?.close()
            } finally {
                data?.close()
            }
        }

        where:
        scenario                        | threshold      || rule                     | subject                    | message
        'zero threshold'                | 0L             || RefusalRule.POSITIVE     | 'large response threshold' | 'Large response threshold must be positive'
        'negative threshold'            | -1L            || RefusalRule.POSITIVE     | 'large response threshold' | 'Large response threshold must be positive'
        'minimum threshold'             | Long.MIN_VALUE || RefusalRule.POSITIVE     | 'large response threshold' | 'Large response threshold must be positive'
        'duplicate destinations'        | 1L             || RefusalRule.DUPLICATE    | 'transport endpoint'       | 'Duplicate transport endpoint'
        'unverified exclusive endpoint' | 1L             || RefusalRule.REGISTRATION | 'exclusive endpoint'       | 'Exclusive endpoint requires verified registration'
        'unexpected dependency failure' | null           || RefusalRule.FAILED       | 'http transport assembly'  | 'HTTP transport assembly failed'
    }

    def "HTTP assembly accepts a positive threshold without acquiring or refusing a permit"() {
        given:
        def data = new HttpTransportTestData()
        def permits = Mock(LargeResponsePermits) { thresholdBytes() >> 1L }
        def log = new HttpRefusalEvents()

        when:
        def sender = data.open(permits: permits)
        boolean inputOpen = !data.time.isShutdown()
        data.closeAndDrain(sender)

        then:
        0 * permits.acquire(_, _)
        verifyAll {
            inputOpen
            sender.isTerminated()
            data.time.isShutdown()
            data.peer.requests.isEmpty()
            log.empty
        }

        cleanup:
        try {
            log?.close()
        } finally {
            data?.close()
        }
    }

    private static def exclusiveEndpoint(HttpTransportTestData data) {
        def slot = new PhysicalSlot(new BackendId('assembly-backend'), 1)
        def candidate = new SlotCandidate(new InstanceId('assembly-instance'), slot, new SlotGeneration(1L))
        def bound = BUDGET.dividedBy(2)
        def limit = new SlotRegistration.ExclusiveLimit(bound, 1, bound, Bytes.copyOf([1] as byte[]))
        def registration = SlotRegistration.builder().candidates(Set.of(candidate)).exclusiveLimits([(slot): limit]).build()
        data.endpoint(slotRegistration: registration)
    }
}
