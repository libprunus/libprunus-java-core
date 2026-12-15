package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesWire.*

import java.time.Duration
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.openai.responses.fixture.CloudResponsesHarness
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.RefusalReason
import org.libprunus.ai.outcome.RetryAfter
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ResponsesRejectionIntegrationSpec extends Specification {
    private static final String REDIRECT_TARGET = 'https://redirected.example/v1/responses'
    private static final String TOO_LARGE_DELAY = '99999999999999999999'
    private static final int RATE_LIMITED = 429
    private enum Control { NO_ERROR_FIELDS, LEGACY_QUOTA_CODE_ONLY, LEGACY_RATE_CODE_ONLY, SLOW_DOWN_WITHOUT_TYPE, SLOW_DOWN_UNDER_OTHER_TYPE,
        SLOW_DOWN_AS_PLAIN_TEXT, BROKEN_ENVELOPE, PLAIN_TEXT_BUSY }

    private CloudResponsesHarness host

    def cleanup() {
        host?.close()
    }

    def 'a proven slow-down rejection on #delivery is turned away with the delay and code the response reported'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(jsonReply(RATE_LIMITED, errorBody(type: 'rate_limit_error', code: 'slow_down'), ['Retry-After': ['60']]))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.TurnedAway
            result.outcome().delay() == new RetryAfter.Valid(Duration.ofSeconds(60))
            result.outcome().evidence().transport().status() == Optional.of(RATE_LIMITED)
            result.outcome().evidence().transport().providerCode() == Optional.of('slow_down')
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            host.peer.requests().size() == 1
        }

        where:
        delivery << DELIVERIES
    }

    def 'a proven slow-down rejection keeps the parse result of its Retry-After field: #field'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(jsonReply(RATE_LIMITED, errorBody(type: 'rate_limit_error', code: 'slow_down'), fields))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.TurnedAway
            result.outcome().delay() == expected
            host.peer.requests().size() == 1
        }

        where:
        field     | fields                        || expected
        '60'      | ['Retry-After': ['60']]       || new RetryAfter.Valid(Duration.ofSeconds(60))
        '0'       | ['Retry-After': ['0']]        || new RetryAfter.Valid(Duration.ZERO)
        'missing' | [:]                           || new RetryAfter.Missing()
        'soon'    | ['Retry-After': ['soon']]     || new RetryAfter.Invalid()
    }

    def 'a proven slow-down rejection whose Retry-After exceeds the representable range keeps the original field'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(jsonReply(RATE_LIMITED, errorBody(type: 'rate_limit_error', code: 'slow_down'), ['Retry-After': [TOO_LARGE_DELAY]]))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.TurnedAway
            result.outcome().delay() instanceof RetryAfter.TooLarge
            result.outcome().delay().original().fieldValue() == TOO_LARGE_DELAY
            host.peer.requests().size() == 1
        }
    }

    def 'a confirmed #status rejection keeps its provider code and returns the mapped refusal without resending'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(jsonReply(status, errorBody(code: code)))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Refused
            result.outcome().reason() == reason
            result.outcome().evidence().transport().status() == Optional.of(status)
            result.outcome().evidence().transport().providerCode() == Optional.of(code)
            result.handoff() instanceof HandoffEvidence.Proven
            result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
            host.peer.requests()*.path() == ['/v1/responses']
        }

        where:
        status       | code                                || reason
        400          | 'invalid_value'                     || RefusalReason.INVALID_REQUEST
        401          | 'invalid_api_key'                   || RefusalReason.AUTHENTICATION
        403          | 'permission_denied'                 || RefusalReason.PERMISSION
        404          | 'model_not_found'                   || RefusalReason.MODEL_OR_RESOURCE_UNAVAILABLE
        413          | 'request_too_large'                 || RefusalReason.TOO_LARGE
        RATE_LIMITED | 'organization_spend_limit_exceeded' || RefusalReason.SPEND_LIMIT
    }

    def 'a #control rejection on #delivery preserves the proven outcome and is not sent again'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(rejection(control))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            if (control in [Control.SLOW_DOWN_AS_PLAIN_TEXT, Control.BROKEN_ENVELOPE, Control.PLAIN_TEXT_BUSY]) {
                assert result.outcome() instanceof CallOutcome.Uncertain
                assert !(result.outcome() instanceof CallOutcome.TurnedAway)
                assert !(result.outcome() instanceof CallOutcome.Refused)
            } else {
                assert result.handoff() instanceof HandoffEvidence.Proven
                assert result.handoff().basis() == HandoffBasis.TRUSTED_RESPONSE
                if (control == Control.LEGACY_QUOTA_CODE_ONLY) {
                    assert result.outcome() instanceof CallOutcome.Refused
                    assert result.outcome().reason() == RefusalReason.SPEND_LIMIT
                    assert result.outcome().evidence().transport().providerCode() == Optional.of('insufficient_quota')
                } else {
                    def expectedCode = switch (control) {
                        case Control.NO_ERROR_FIELDS -> Optional.empty()
                        case Control.LEGACY_RATE_CODE_ONLY -> Optional.of('rate_limit_exceeded')
                        case Control.SLOW_DOWN_WITHOUT_TYPE, Control.SLOW_DOWN_UNDER_OTHER_TYPE -> Optional.of('slow_down')
                        default -> throw new AssertionError(control)
                    }
                    assert result.outcome() instanceof CallOutcome.TurnedAway
                    assert result.outcome().delay() == new RetryAfter.Valid(Duration.ofSeconds(60))
                    assert result.outcome().evidence().transport().providerCode() == expectedCode
                }
            }
            result.outcome().evidence().transport().status() == Optional.of(RATE_LIMITED)
            host.peer.requests().size() == 1
        }

        where:
        [delivery, control] << [DELIVERIES, Control.values().toList()].combinations()
    }

    def 'a slow-down envelope under a status that proves nothing is uncertain and not sent again'() {
        given:
        host = new CloudResponsesHarness()
        host.script.then(jsonReply(500, errorBody(type: 'rate_limit_error', code: 'slow_down'), ['Retry-After': ['60']]))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Uncertain
            !(result.outcome() instanceof CallOutcome.TurnedAway)
            result.outcome().evidence().transport().status() == Optional.of(500)
            host.peer.requests().size() == 1
        }
    }

    def 'a #status answer on #delivery is returned as the redirect it is and no second destination is contacted'() {
        given:
        host = new CloudResponsesHarness(delivery: delivery)
        host.script.then(PeerReply.sized(status, [Location: [REDIRECT_TARGET]], Bytes.copyOf(new byte[0])))

        when:
        def result = host.prepareAndSend()

        then:
        verifyAll {
            result.outcome() instanceof CallOutcome.Redirected
            result.outcome().response().status() == status
            result.outcome().response().headers().find { it.name().equalsIgnoreCase('Location') }?.value() == REDIRECT_TARGET
            host.peer.requests().size() == 1
        }

        where:
        [delivery, status] << [DELIVERIES, [301, 302, 307, 308]].combinations()
    }

    private static PeerReply rejection(Control control) {
        def slowDown = errorBody(type: 'rate_limit_error', code: 'slow_down')
        def delay = ['Retry-After': ['60']]
        switch (control) {
            case Control.NO_ERROR_FIELDS -> jsonReply(RATE_LIMITED, '{"error":{"message":"Rejected"}}', delay)
            case Control.LEGACY_QUOTA_CODE_ONLY -> jsonReply(RATE_LIMITED, errorBody(code: 'insufficient_quota'))
            case Control.LEGACY_RATE_CODE_ONLY -> jsonReply(RATE_LIMITED, errorBody(code: 'rate_limit_exceeded'), delay)
            case Control.SLOW_DOWN_WITHOUT_TYPE -> jsonReply(RATE_LIMITED, errorBody(code: 'slow_down'), delay)
            case Control.SLOW_DOWN_UNDER_OTHER_TYPE -> jsonReply(RATE_LIMITED, errorBody(type: 'invalid_request_error', code: 'slow_down'), delay)
            case Control.SLOW_DOWN_AS_PLAIN_TEXT -> textReply(status: RATE_LIMITED, mediaType: 'text/plain', body: slowDown, headers: delay)
            case Control.BROKEN_ENVELOPE -> jsonReply(RATE_LIMITED, slowDown.dropRight(1), delay)
            case Control.PLAIN_TEXT_BUSY -> textReply(status: RATE_LIMITED, mediaType: 'text/plain', body: 'busy')
        }
    }

}
