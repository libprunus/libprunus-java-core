package org.libprunus.ai.outcome

import java.time.Duration
import org.libprunus.ai.usage.NormalizedUsage
import org.libprunus.ai.usage.WriteTierShape
import spock.lang.Specification

class BatchReplyObservationsSpec extends Specification {
    private static final NormalizedUsage USAGE = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT).build()
    private static final ExecutedAnswer ANSWER = new ExecutedAnswer.Candidate(new Answer.Text('Green'))

    def 'a successful reply issues one answered outcome that carries its transport evidence and unverified processing'() {
        given:
        def transport = TransportEvidence.builder().status(200).build()
        def reply = OriginalObservations.forBatchReply(transport)

        when:
        def outcome = reply.answered(ANSWER, USAGE)

        then:
        verifyAll {
            outcome.answer() == ANSWER
            outcome.evidence().transport() == transport
            outcome.evidence().processing() instanceof ObservedProcessing.Unverified
            outcome.evidence().usage() == USAGE
        }
    }

    def 'a reply issues no second outcome'() {
        given:
        def reply = OriginalObservations.forBatchReply(TransportEvidence.builder().status(200).build())
        reply.answered(ANSWER, USAGE)

        when:
        reply.answered(ANSWER, USAGE)

        then:
        thrown(IllegalStateException)
    }

    def 'a rejection reply issues a refusal or a turn-away and never an answer'() {
        given:
        def delay = new RetryAfter.Valid(Duration.ofSeconds(3))
        def transport = TransportEvidence.builder().status(429).retryAfter(delay).build()

        when:
        def turned = OriginalObservations.forBatchReply(transport).turnedAway(delay)
        def refused = OriginalObservations.forBatchReply(TransportEvidence.builder().status(403).build())
            .refused(RefusalReason.PERMISSION)
        OriginalObservations.forBatchReply(transport).answered(ANSWER, USAGE)

        then:
        verifyAll {
            turned.delay() == delay
            refused.reason() == RefusalReason.PERMISSION
        }
        thrown(IllegalStateException)
    }

    def 'a reply whose evidence does not fit the outcome issues nothing'() {
        given:
        def transport = TransportEvidence.builder().status(status).problems(problems).build()

        when:
        OriginalObservations.forBatchReply(transport).refused(RefusalReason.PERMISSION)

        then:
        thrown(IllegalStateException)

        where:
        status | problems
        200    | Set.of()
        403    | Set.of(ObservationProblem.RESPONSE_INVALID)
    }
}
