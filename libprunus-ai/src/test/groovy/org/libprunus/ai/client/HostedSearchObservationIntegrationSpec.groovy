package org.libprunus.ai.client

import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.request.fixture.RequestTestData.generationBuilder

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.SearchExecution
import org.libprunus.ai.protocol.ProtocolTransport
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.request.CallRequest
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.request.ToolSelectionMode
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import spock.lang.Specification

class HostedSearchObservationIntegrationSpec extends Specification {
    def 'the original request determines search applicability when the decoder issues no search proof'() {
        given:
        def host = new StandaloneCalls()
        def client = host.client()
        def prepared = client.prepare(request(host, search))
        assert prepared instanceof Preparation.Prepared
        def call = prepared.call()
        def options = SendOptions.builder().window(host.time.original()).build()

        when:
        def result = client.send(call, options)

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            result.outcome().evidence().searchExecution() == expected
            result.outcome().evidence().search().empty
            host.peer.requests()*.body() == [call.request().body()]
        }

        cleanup:
        host?.close()

        where:
        search                                                              || expected
        new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()) || Optional.of(SearchExecution.UNVERIFIED)
        new SearchRequest.Off()                                              || Optional.empty()
    }

    def 'a missing terminal reports the applicable search state and withholds every search count'() {
        given:
        def host = new StandaloneCalls()
        def prepared = host.client().prepare(request(host, search))
        assert prepared instanceof Preparation.Prepared
        def call = prepared.call()
        def options = SendOptions.builder().window(host.time.original()).build()
        def workers = Executors.newSingleThreadExecutor()
        def transport = Mock(ProtocolTransport)
        def ticket = Stub(TransportSubmission.Ticket)
        def transportExchange = Mock(TransportExchange)
        def sender = new CallSender(transport, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), PROFILE,
            new ObservationDelivery(workers, 1))
        TransportSubmission.OriginalAttempt reservedAttempt

        when:
        def result = sender.send(call, options)

        then:
        1 * transport.tryReserve(_) >> { TransportSubmission.OriginalAttempt original ->
            reservedAttempt = original
            Optional.of(ticket)
        }
        1 * transport.submit({ it.ticket().is(ticket) }) >> transportExchange
        1 * transportExchange.completion() >> {
            CompletableFuture.completedFuture(TransportExchange.Result.builder(reservedAttempt).executeEntered().uncertain())
        }
        1 * transportExchange.close()
        0 * transport._
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            result.outcome().evidence().searchExecution() == execution
            result.outcome().evidence().usage().quantity(Dimension.SEARCH) == quantity
            result.outcome().evidence().search().empty
            host.peer.requests().empty
        }

        cleanup:
        try {
            if (workers != null) {
                workers.shutdownNow()
                assert workers.awaitTermination(WAIT.toNanos(), TimeUnit.NANOSECONDS): 'Stopping call observation worker'
            }
        } finally {
            host?.close()
        }

        where:
        search                                                                  || execution                               | quantity
        new SearchRequest.OnDemand(SearchMode.NETWORK, new SearchDomains.All()) || Optional.of(SearchExecution.UNVERIFIED) | new Quantity.Unreported()
        new SearchRequest.Off()                                                 || Optional.empty()                        | new Quantity.NotApplicable()
    }

    private static CallRequest request(StandaloneCalls host, SearchRequest search) {
        def original = host.request()
        CallRequest.builder().route(original.route()).cache(original.cache()).partition(original.partition().orElseThrow())
            .input(generationBuilder(instruction: host.instruction, search: search,
                tools: new ToolOffer.Offered([], ToolSelectionMode.SINGLE)).build()).build()
    }
}
