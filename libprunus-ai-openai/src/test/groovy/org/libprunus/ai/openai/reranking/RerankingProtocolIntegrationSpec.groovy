package org.libprunus.ai.openai.reranking

import static org.libprunus.ai.openai.registration.fixture.RerankingFixture.*

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.time.Duration
import org.libprunus.ai.catalog.*
import org.libprunus.ai.client.*
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.*
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.registration.fixture.RerankingFixture
import org.libprunus.ai.outcome.*
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt
import org.libprunus.ai.protocol.VerifiedDirectRoute
import org.libprunus.ai.request.*
import org.libprunus.ai.routing.*
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import spock.lang.Specification

class RerankingProtocolIntegrationSpec extends Specification {
    private enum Proof {
        ORIGINAL,
        FOREIGN_RECEIVER,
        FOREIGN_ATTEMPT
    }

    def "the original reranking exchange requests every score and settles #scenario"() {
        given:
        def rankedRows = indices.withIndex().collect { value, position ->
            JsonOutput.toJson([index: value, note:[position:position]]).dropRight(1) +
                ',"relevance_score":' + scores[position] + '}'
        }
        def modelName = JsonOutput.toJson(MODEL)
        def body = '{"object":"list","model":' + modelName + ',"results":[' + rankedRows.join(',') +
            '],"usage":{"prompt_tokens":9},"details":{"samples":[0]}}'
        def peer = ModelPeer.onLoopback({ ignored -> PeerReply.json(body) })
        def endpoint = EndpointRegistration.builder().destination(DESTINATION).origin(peer.origin()).region('local')
            .authentication(EndpointAuthentication.none())
            .sendDomain(new SendDomain('send')).quotaDomain(new QuotaDomain('quota')).cacheDomain(DOMAIN)
            .isolation(CacheIsolation.SHARED).connectTimeout(Duration.ofSeconds(5)).build()
        def model = RerankingFixture.model()
        def actual = new ObservedProcessing.Verified(ROUTE.processing(), ProcessingEvidenceBasis.VERIFIED_ROUTE_GUARANTEE)
        def pool = new VerifiedDirectRoute.RankPool(model, ROUTE, peer.origin(), DESTINATION, 'b11556',
            { original ->
                def receiver = proof == Proof.FOREIGN_RECEIVER ? new DestinationBinding(DESTINATION.endpoint(),
                    new ReceiverId('neighbor'), DESTINATION.account()) : DESTINATION
                if (proof == Proof.FOREIGN_ATTEMPT) {
                    original = OriginalAttempt.builder(ConstructionBounds.PROFILE)
                        .model(model.identity().key())
                        .exchange(original.exchange()).route(original.route()).operation(original.operation())
                        .destination(original.destination()).request(original.request()).window(original.window())
                        .cancellation(original.cancellation()).retryAfterInspection(original.retryAfterInspection()).build()
                }
                Optional.of(new VerifiedDirectRoute.ProcessingFact(original, receiver, actual))
            })
        def provider = OpenAi.protocols()
        def client = ModelClient.builder().endpoint(endpoint).model(model).protocol(provider)
            .directRoutes({ id, route -> Optional.of(pool) }).instructions(InstructionBindings.of([]))
            .maximumConcurrentExchanges(1).build()
        def request = CallRequest.builder()
            .route(RouteSelection.builder().model(model.identity()).delivery(Delivery.SINGLE).processing(ROUTE.processing()).build())
            .cache(CacheIntent.DISABLED).input(new Reranking('q', ['a', 'bb', 'ccc'], 1)).build()
        def prepared = client.prepare(request)

        when:
        def result = client.send(prepared.call(), SendOptions.builder().window(new ClientWindow().original()).build())

        then:
        peer.requests().size() == 1
        peer.requests().first().method() == 'POST'
        peer.requests().first().path() == '/v1/rerank'
        new JsonSlurper().parse(peer.requests().first().body().toArray()) ==
            [model:MODEL, query:'q', documents:['a','bb','ccc'], top_n:3]
        if (proof != Proof.ORIGINAL) {
            assert result.outcome() instanceof CallOutcome.Uncertain
            assert result.outcome().evidence().processing() instanceof ObservedProcessing.Unverified
        } else {
            assert result.outcome() instanceof CallOutcome.Answered
            assert result.outcome().evidence().processing() == actual
            def usage = result.outcome().evidence().usage()
            assert usage.quantity(Dimension.TOTAL_INPUT) instanceof Quantity.Reported
            assert usage.quantity(Dimension.TOTAL_INPUT).value() == 9
            assert usage.checks().isEmpty()
            if (winner != null) {
                assert result.outcome().answer().value().documents() == [new RankedDocument(winner, expectedScore)]
            } else {
                assert result.outcome().answer() == new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_INVALID)
            }
        }

        cleanup:
        try {
            client?.shutdown()
            if (client != null) assert client.awaitTermination(ClientWindow.WAIT) == org.libprunus.ai.client.CloseOutcome.TERMINATED
        } finally {
            peer?.close()
        }

        where:
        scenario                  | indices             | scores                   | proof                  || winner | expectedScore
        'tie'                     | [2, 0, 1]           | ['0.8', '0.80', '0.2']   | Proof.ORIGINAL         || 0      | 0.80G
        'largest exponent'        | [2, 0, 1]           | ['1E+2147483647', '1', '2'] | Proof.ORIGINAL      || 2      | new BigDecimal('1e2147483647')
        'descending score'        | [2, 0, 1]           | ['-0.5', '-7', '-1']     | Proof.ORIGINAL         || 2      | -0.5G
        'duplicate index'         | [2, 0, 0]           | ['0.8', '0.8', '0.2']    | Proof.ORIGINAL         || null   | null
        'missing index'           | [2, 0]              | ['0.8', '0.8']           | Proof.ORIGINAL         || null   | null
        'outside index'           | [3, 0, 1]           | ['0.8', '0.8', '0.2']    | Proof.ORIGINAL         || null   | null
        'non-integral index'      | [2.5, 0, 1]         | ['0.8', '0.8', '0.2']    | Proof.ORIGINAL         || null   | null
        'extra ranked row'        | [2, 0, 1, 2]        | ['0.8', '0.8', '0.2', '1'] | Proof.ORIGINAL       || null   | null
        'non-numeric score'       | [2, 0, 1]           | ['"Infinity"', '1', '2'] | Proof.ORIGINAL         || null   | null
        'unrepresentable score'   | [2, 0, 1]           | ['1e2147483648', '1', '2'] | Proof.ORIGINAL       || null   | null
        'oversized exponent with representable scale' | [2, 0, 1] | ['1.0E+2147483648', '1', '2'] | Proof.ORIGINAL   || null   | null
        'unrepresentable scale'   | [2, 0, 1]           | ['1e-2147483648', '1', '2'] | Proof.ORIGINAL     || null   | null
        'foreign receiver'        | [2, 0, 1]           | ['0.8', '0.8', '0.2']    | Proof.FOREIGN_RECEIVER || null   | null
        'foreign attempt'         | [2, 0, 1]           | ['0.8', '0.8', '0.2']    | Proof.FOREIGN_ATTEMPT  || null   | null
    }
}
