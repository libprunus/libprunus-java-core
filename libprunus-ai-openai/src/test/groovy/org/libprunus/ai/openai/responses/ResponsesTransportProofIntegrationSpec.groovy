package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.*

import groovy.json.JsonOutput
import java.time.Instant
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ReceiverId
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.wire.ReceiveBoundary
import spock.lang.Specification

class ResponsesTransportProofIntegrationSpec extends Specification {
    private static final ExchangeId NEIGHBOR = new ExchangeId('neighbor')
    private static final int REPORTED_TOKENS = 7
    private enum Proof { ORIGINAL, OTHER_ROUTE, OTHER_RECEIVER, OTHER_REQUEST, NO_EXECUTE, UNCERTAIN, NO_HANDOFF,
        OTHER_HANDOFF, TRANSPORT_PROBLEM, OTHER_STATUS, NO_EOF }
    private enum Stream { ORIGINAL, BAD_EVENT_NAME, NO_TYPE, NON_OBJECT, BAD_START_STATUS, FOREIGN_START,
        LONG_ID, SAME_SEQUENCE_OTHER_END, SAME_SEQUENCE_INCOMPLETE, EXTRA_TERMINAL }

    def 'a terminal response releases output and usage only with its original #proof transport proof'() {
        given:
        def prepared = prepare()
        def wire = JsonOutput.toJson(envelope(usage: [output_tokens: REPORTED_TOKENS]))
        def attempt = { original ->
            switch (proof) {
                case Proof.OTHER_ROUTE -> {
                    def route = prepared.route().operation()
                    original.route(new OperationRoute(route.operation(), route.delivery(), new ProcessingId('neighbor')))
                }
                case Proof.OTHER_RECEIVER -> original.destination(new DestinationBinding(DESTINATION.endpoint(), new ReceiverId('neighbor'), DESTINATION.account()))
                case Proof.OTHER_REQUEST -> original.request(prepare().request())
                case Proof.ORIGINAL, Proof.NO_EXECUTE, Proof.UNCERTAIN, Proof.NO_HANDOFF, Proof.OTHER_HANDOFF,
                        Proof.TRANSPORT_PROBLEM, Proof.OTHER_STATUS, Proof.NO_EOF -> { }
            }
        }
        def receipt = { original, ledger ->
            def boundary = switch (proof) {
                case Proof.NO_EOF -> ReceiveBoundary.open(ReceiveBoundary.Format.JSON, RECEPTION) { ReceiveBoundary.RecordDisposition.ACCEPT }
                default -> ledger
            }
            def evidence = TransportEvidence.builder().status(proof == Proof.OTHER_STATUS ? 206 : 200)
            if (proof == Proof.TRANSPORT_PROBLEM) evidence.problems(Set.of(ObservationProblem.ORDER_INVALID))
            def result = TransportExchange.Result.builder(original).receiveLedger(boundary).evidence(evidence.build())
            if (proof != Proof.NO_EXECUTE) result.executeEntered()
            if (proof != Proof.NO_HANDOFF) result.handoff(new HandoffEvidence.Proven(
                proof == Proof.OTHER_HANDOFF ? NEIGHBOR : EXCHANGE, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH))
            proof == Proof.UNCERTAIN ? result.uncertain() : result.received()
        }

        when:
        def completion = replay(prepared, wire, [originalAttempt: attempt, completionProof: receipt])

        then:
        verifyAll {
            settled(completion) == (proof == Proof.ORIGINAL)
            (settled(completion) ? completion.answer().value().text() : null) == (proof == Proof.ORIGINAL ? ResponsesPeerReplies.ANSWER_TEXT : null)
            (settled(completion) ? completion.evidence().usage().quantity(Dimension.OUTPUT).value() : null) ==
                (proof == Proof.ORIGINAL ? (long) REPORTED_TOKENS : null)
        }

        where:
        proof << Proof.values()
    }

    def 'only one registered content type admits the full response'() {
        given:
        def prepared = prepare()
        def wire = JsonOutput.toJson(envelope(usage: [output_tokens: REPORTED_TOKENS]))

        when:
        def completion = replay(prepared, wire, [headers: headers])

        then:
        verifyAll {
            (settled(completion) ? completion.answer().value().text() : null) == answer
            (settled(completion) ? completion.evidence().usage().quantity(Dimension.OUTPUT).value() : null) == tokens
        }

        where:
        headers                                                                                  || answer       | tokens
        [['X-Response-Trace', 'trace'], ['Content-Type', 'application/json']]                    || ResponsesPeerReplies.ANSWER_TEXT | (long) REPORTED_TOKENS
        [['X-Response-Trace', 'trace']]                                                          || null         | null
        [['Content-Type', 'application/json'], ['content-type', 'application/json']]           || null         | null
    }

    def 'a stream cannot release a terminal answer from an incorrectly bound or framed observation'() {
        given:
        def prepared = prepare(delivery: Delivery.STREAM)
        def completed = envelope(usage: [output_tokens: REPORTED_TOKENS])
        def original = event(0, 'response.created', [response: envelope(status: 'in_progress', output: [])])
        def terminal = event(1, 'response.completed', [response: completed])
        def records = switch (stream) {
            case Stream.ORIGINAL -> original + terminal
            case Stream.BAD_EVENT_NAME -> original + 'event: response.in_progress\n' + terminal
            case Stream.NO_TYPE -> original + event(1, 'ignored', [type: null]) + terminal
            case Stream.NON_OBJECT -> original + 'data: []\n\n' + terminal
            case Stream.BAD_START_STATUS -> event(0, 'response.created', [response: completed]) + terminal
            case Stream.FOREIGN_START -> event(0, 'response.created', [response: envelope(status: 'in_progress', model: 'other')]) + terminal
            case Stream.LONG_ID -> event(0, 'response.created', [response: envelope(status: 'in_progress',
                id: 'x' * (org.libprunus.ai.construction.ConstructionBounds.PROFILE.identifierLength() + 1))]) + terminal
            case Stream.SAME_SEQUENCE_OTHER_END -> original + event(0, 'response.completed', [response: completed])
            case Stream.SAME_SEQUENCE_INCOMPLETE -> original + event(0, 'response.incomplete',
                [response: envelope(status: 'incomplete', incomplete_details: [reason: 'max_output_tokens'])])
            case Stream.EXTRA_TERMINAL -> original + terminal + event(2, 'response.completed', [response: completed])
        }

        when:
        def result = replay(prepared, records)

        then:
        verifyAll {
            settled(result) == (stream == Stream.ORIGINAL)
            (settled(result) ? result.answer().value().text() : null) == (stream == Stream.ORIGINAL ? ResponsesPeerReplies.ANSWER_TEXT : null)
            (settled(result) ? result.evidence().usage().quantity(Dimension.OUTPUT).value() : null) ==
                (stream == Stream.ORIGINAL ? (long) REPORTED_TOKENS : null)
        }

        where:
        stream << Stream.values()
    }
}
