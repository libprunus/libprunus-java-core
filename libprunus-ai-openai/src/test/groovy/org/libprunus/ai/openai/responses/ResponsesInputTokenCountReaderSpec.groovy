package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.EXCHANGE
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.DESTINATION
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.RECEPTION
import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.bytes

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.catalog.OperationRoute
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.outcome.RefusalReason
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.protocol.TransportSubmission
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.ai.wire.ReceiveBoundary
import org.libprunus.json.JsonNumber
import spock.lang.Specification

class ResponsesInputTokenCountReaderSpec extends Specification {
    private static final String LABEL = '"object":"response.input_tokens"'
    private static final String COMPLETE_ERROR = '"type":"invalid_request_error","message":"text","param":null'
    private static final Set<ObservationProblem> INVALID_RESPONSE = Set.of(ObservationProblem.RESPONSE_INVALID)
    private static final OperationRoute ROUTE = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId('selected'))

    private static def finished(int status, String body, int evidenceStatus = status) {
        def reader = new ResponsesInputTokenCountReader(RECEPTION)
        def receivedHeaders = ReceivedHeaders.builder(RECEPTION)
        receivedHeaders.accept('Content-Type', 'application/json')
        def head = TransportExchange.ResponseHead.builder(ConstructionBounds.PROFILE).status(status)
            .headers(receivedHeaders.build()).observedAt(Instant.EPOCH).build()
        reader.head(head)
        def boundary = ReceiveBoundary.open(ReceiveBoundary.Format.JSON, RECEPTION) { record -> reader.record(record) }
        boundary.acceptWire(bytes(body).asReadOnlyBuffer(), boundary::acceptDecoded)
        boundary.finish()
        def header = Header.builder(ConstructionBounds.PROFILE).name('Content-Type').value('application/json').build()
        def original = TransportSubmission.OriginalAttempt.builder(ConstructionBounds.PROFILE)
            .model(new ModelKey('catalog'))
            .exchange(EXCHANGE).route(ROUTE).operation(AdmissionOperation.INPUT_TOKEN_COUNT)
            .destination(DESTINATION)
            .request(new FrozenRequest(HttpMethod.POST, '/v1/responses/input_tokens', [header], bytes('{}')))
            .window(ControlledWindow.starting(Duration.ofSeconds(1), { 0L }))
            .cancellation(CancellationSignal.none()).build()
        def received = TransportExchange.Result.builder(original).executeEntered().receiveLedger(boundary)
            .handoff(new HandoffEvidence.Proven(EXCHANGE, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH))
            .evidence(TransportEvidence.builder().status(evidenceStatus).build()).received()
        reader.finish(original, received)
    }

    def "a complete count envelope with the integer #literal is counted with its original numeral and no problem"() {
        when:
        def decoded = finished(200, """{${LABEL},"input_tokens":${literal}}""")

        then:
        verifyAll {
            decoded.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber(literal))
            decoded.providerCode().empty
            decoded.problems().empty
        }

        where:
        literal << ['123', '0', '9223372036854775808', '12.0', '1.2e1', '100e-2',
                    '1.2E+0001', '1e+1000000000', '-0.0e-1000000000']
    }

    def "a 200 body that #defect is uncertain, records the invalid response and never yields a count"() {
        when:
        def decoded = finished(200, body)

        then:
        verifyAll {
            decoded.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(decoded.outcome() instanceof InputTokenCountOutcome.Counted)
            decoded.providerCode().empty
            decoded.problems() == INVALID_RESPONSE
        }

        where:
        defect                      | body
        'has a fractional count'    | """{${LABEL},"input_tokens":5.5}"""
        'has a negative-exponent fraction' | """{${LABEL},"input_tokens":5e-1}"""
        'has too few trailing zeros'       | """{${LABEL},"input_tokens":10e-2}"""
        'has a large negative exponent'   | """{${LABEL},"input_tokens":1e-1000000000}"""
        'has a string count'        | """{${LABEL},"input_tokens":"5"}"""
        'has a null count'          | """{${LABEL},"input_tokens":null}"""
        'lacks the count member'    | """{${LABEL}}"""
        'lacks the object label'    | '{"input_tokens":5}'
        'carries another label'     | '{"object":"response","input_tokens":5}'
    }

    def "a 200 head whose delivered evidence reports another status is uncertain and records the invalid response"() {
        when:
        def decoded = finished(200, """{${LABEL},"input_tokens":5}""", 500)

        then:
        verifyAll {
            decoded.outcome() instanceof InputTokenCountOutcome.Uncertain
            decoded.providerCode().empty
            decoded.problems() == INVALID_RESPONSE
        }
    }

    def "a complete 400 error response is refused as an invalid request and keeps its provider code"() {
        when:
        def decoded = finished(400, """{"error":{${COMPLETE_ERROR},"code":${code}}}""")

        then:
        verifyAll {
            decoded.outcome() == new InputTokenCountOutcome.Refused(RefusalReason.INVALID_REQUEST)
            decoded.providerCode() == expectedCode
            decoded.problems().empty
        }

        where:
        code                | expectedCode
        '"invalid_value"'   | Optional.of('invalid_value')
        'null'              | Optional.empty()
    }

    def "a 400 error response that #defect is uncertain, never refused, and keeps the provider code it carries"() {
        when:
        def decoded = finished(400, body)

        then:
        verifyAll {
            decoded.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(decoded.outcome() instanceof InputTokenCountOutcome.Refused)
            decoded.providerCode() == expectedCode
            decoded.problems().empty
        }

        where:
        defect                   | body                                                                                      | expectedCode
        'lacks its message'      | '{"error":{"type":"invalid_request_error","code":"invalid_value","param":null}}'        | Optional.of('invalid_value')
        'lacks its type'         | '{"error":{"message":"text","code":"invalid_value","param":null}}'                       | Optional.of('invalid_value')
        'lacks its code member'  | '{"error":{"type":"invalid_request_error","message":"text","param":null}}'               | Optional.empty()
        'has a numeric code'    | '{"error":{"type":"invalid_request_error","message":"text","code":1,"param":null}}'      | Optional.empty()
        'lacks its param member' | '{"error":{"type":"invalid_request_error","message":"text","code":"invalid_value"}}'      | Optional.of('invalid_value')
        'has a numeric param'    | '{"error":{"type":"invalid_request_error","message":"text","code":"invalid_value","param":1}}' | Optional.of('invalid_value')
        'has no error object'    | '{"message":"text"}'                                                                     | Optional.empty()
    }

    def "a 429 reply is uncertain, never refused or turned away, and keeps its provider code and no problem"() {
        when:
        def decoded = finished(429, """{"error":{${COMPLETE_ERROR},"code":"${code}"}}""")

        then:
        verifyAll {
            decoded.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(decoded.outcome() instanceof InputTokenCountOutcome.Refused)
            !(decoded.outcome() instanceof InputTokenCountOutcome.TurnedAway)
            decoded.providerCode() == Optional.of(code)
            decoded.problems().empty
        }

        where:
        code << ['rate_limit_exceeded', 'insufficient_quota']
    }
}
