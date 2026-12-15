package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.COUNT_PATH
import static org.libprunus.ai.openai.responses.fixture.InputTokenCountCalls.countOf
import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.DELIVERIES

import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.openai.responses.fixture.ResponsesFixtures
import org.libprunus.ai.openai.responses.fixture.ResponsesPeerReplies
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.InputTokenCountOutcome
import org.libprunus.json.JsonNumber
import org.libprunus.json.JsonObject
import spock.lang.Specification

class ResponsesInputTokenCountIntegrationSpec extends Specification {
    private static final String LABEL = '"object":"response.input_tokens"'
    private static final int OVERSIZE_PADDING = ResponsesFixtures.BUDGET + 1
    private enum Malformation { WRONG_LABEL, MISSING_LABEL, MISSING_COUNT, STRING_COUNT, FRACTIONAL_COUNT, FRACTIONAL_EXPONENT_COUNT,
        NULL_COUNT, BOOLEAN_COUNT, DUPLICATE_COUNT, DUPLICATE_LABEL, INVALID_JSON, ARRAY_BODY, EMPTY_BODY, WRONG_MEDIA_TYPE,
        TRUNCATED_BODY, DISCONNECTED_AFTER_COMPLETE_BODY, OVERSIZE_BODY }
    private enum Foreign { GENERATED_ANSWER, EVENT_STREAM, USAGE_ONLY_OBJECT }

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'a complete count envelope with the integer #literal is counted with its original numeral'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(PeerReply.json("""{${LABEL},"input_tokens":${literal}}"""))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Counted
            result.outcome().inputTokens() == new JsonNumber(literal)
            result.path() == Optional.of(COUNT_PATH)
            result.evidence().status() == Optional.of(200)
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            host.peer.requests()*.path() == [COUNT_PATH]
        }

        where:
        literal << ['123', '0', '9223372036854775808', '123456789012345678901234567890', '12.0', '1.2e1', '1e2', '0e0',
                    '0.00', '100e-2', '-1']
    }

    def 'the count is read from a #layout envelope without regard to member order'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(PeerReply.json(body))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.Counted(new JsonNumber('77'))
            host.peer.requests().size() == 1
        }

        where:
        layout                   | body
        'reordered'              | """{"input_tokens":77,${LABEL}}"""
        'extended with members'  | """{"extra":{"nested":[1,{"a":null}]},"input_tokens":77,${LABEL},"more":"text"}"""
    }

    def 'a #malformation count reply on #delivery is uncertain, keeps the received status and never yields a count'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(reply(malformation))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(result.outcome() instanceof InputTokenCountOutcome.Counted)
            result.evidence().status() == Optional.of(200)
            host.peer.requests()*.path() == [COUNT_PATH]
        }

        where:
        [delivery, malformation] << [DELIVERIES, Malformation.values().toList()].combinations()
    }

    def 'a #foreign reply is not a count, so the count is uncertain'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(foreignReply(foreign))
        def call = host.prepared().call()

        when:
        def result = countOf(host.client(), call)

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Uncertain
            !(result.outcome() instanceof InputTokenCountOutcome.Counted)
            host.peer.requests().size() == 1
        }

        where:
        foreign << Foreign.values().toList()
    }

    private static PeerReply reply(Malformation malformation) {
        switch (malformation) {
            case Malformation.WRONG_LABEL -> PeerReply.json('{"object":"response","input_tokens":5}')
            case Malformation.MISSING_LABEL -> PeerReply.json('{"input_tokens":5}')
            case Malformation.MISSING_COUNT -> PeerReply.json("{${LABEL}}")
            case Malformation.STRING_COUNT -> PeerReply.json("""{${LABEL},"input_tokens":"5"}""")
            case Malformation.FRACTIONAL_COUNT -> PeerReply.json("""{${LABEL},"input_tokens":5.5}""")
            case Malformation.FRACTIONAL_EXPONENT_COUNT -> PeerReply.json("""{${LABEL},"input_tokens":5e-1}""")
            case Malformation.NULL_COUNT -> PeerReply.json("""{${LABEL},"input_tokens":null}""")
            case Malformation.BOOLEAN_COUNT -> PeerReply.json("""{${LABEL},"input_tokens":true}""")
            case Malformation.DUPLICATE_COUNT -> PeerReply.json("""{${LABEL},"input_tokens":5,"input_tokens":6}""")
            case Malformation.DUPLICATE_LABEL -> PeerReply.json("""{${LABEL},${LABEL},"input_tokens":5}""")
            case Malformation.INVALID_JSON -> PeerReply.json("""{${LABEL},"input_tokens":5""")
            case Malformation.ARRAY_BODY -> PeerReply.json('[5]')
            case Malformation.EMPTY_BODY -> PeerReply.json('')
            case Malformation.WRONG_MEDIA_TYPE -> PeerReply.sized(200, ['Content-Type': ['text/plain']],
                ResponsesFixtures.bytes("""{${LABEL},"input_tokens":5}"""))
            case Malformation.TRUNCATED_BODY -> PeerReply.truncated('application/json',
                ResponsesFixtures.bytes("""{${LABEL},"input_tokens":5}"""))
            case Malformation.DISCONNECTED_AFTER_COMPLETE_BODY -> PeerReply.interrupted('application/json',
                [ResponsesFixtures.bytes("""{${LABEL},"input_tokens":5}""")])
            case Malformation.OVERSIZE_BODY -> PeerReply.json("""{${LABEL},"input_tokens":5,"padding":"${'x' * OVERSIZE_PADDING}"}""")
        }
    }

    private static PeerReply foreignReply(Foreign foreign) {
        def envelope = ResponsesPeerReplies.envelope(ResponsesFixtures.json([usage: CloudResponsesHarness.USAGE]) as JsonObject)
        switch (foreign) {
            case Foreign.GENERATED_ANSWER -> ResponsesPeerReplies.completed(Delivery.SINGLE, envelope)
            case Foreign.EVENT_STREAM -> ResponsesPeerReplies.completed(Delivery.STREAM, envelope)
            case Foreign.USAGE_ONLY_OBJECT -> PeerReply.json('{"usage":{"input_tokens":12}}')
        }
    }
}
