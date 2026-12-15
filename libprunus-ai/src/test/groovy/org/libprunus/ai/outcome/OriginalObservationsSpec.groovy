package org.libprunus.ai.outcome

import java.lang.invoke.MethodHandles
import java.time.Instant
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import spock.lang.Specification

class OriginalObservationsSpec extends Specification {
    private enum Evidence { FOREIGN_RESULT, FOREIGN_RECEIPT, NO_PROOF }
    def "an external lookup cannot acquire the send authority"() {
        given:
        def external = MethodHandles.publicLookup()

        when:
        OriginalObservations.forSender(external)

        then:
        thrown(IllegalArgumentException)
    }

    def 'a receipt is eligible to issue observations only for its original proved execution'() {
        given:
        def original = new ExchangeId('original')
        def neighbor = new ExchangeId('neighbor')
        def sender = new OriginalObservations.Sender()
        def transport = TransportEvidence.builder().status(200).build()
        def received = evidence == Evidence.FOREIGN_RESULT ? neighbor : original
        def proof = evidence == Evidence.NO_PROOF ? new HandoffEvidence.Unproven() :
            new HandoffEvidence.Proven(evidence == Evidence.FOREIGN_RECEIPT ? neighbor : original,
                HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)

        when:
        sender.received(original, received, proof, transport)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Completion belongs to another exchange'
        sender.uncertain(original, transport).evidence().processing() instanceof ObservedProcessing.Unverified

        where:
        evidence << Evidence.values()
    }

    def 'an original completion preserves a trusted processing mismatch separately from missing evidence'() {
        given:
        def exchange = new ExchangeId('original')
        def proof = new HandoffEvidence.Proven(exchange, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)
        def observations = new OriginalObservations.Sender()
            .received(exchange, exchange, proof, TransportEvidence.builder().status(200).build())
        def mismatch = new ObservedProcessing.Mismatch(ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def answer = new ExecutedAnswer.Candidate(new Answer.Text('Shipment inventory'))
        def usage = OutcomeFacts.usage()

        when:
        def result = observations.answered(exchange, answer, mismatch, usage)

        then:
        verifyAll {
            observations.owns(result)
            result.evidence().processing() instanceof ObservedProcessing.Mismatch
            result.evidence().processing().basis() == ProcessingEvidenceBasis.TRUSTED_RESPONSE
            result.evidence().processing() != new ObservedProcessing.Unverified()
            result.evidence().usage() == usage
        }
    }

    def 'a processing mismatch requires its evidence basis'() {
        given:
        ProcessingEvidenceBasis missingBasis = null

        when:
        new ObservedProcessing.Mismatch(missingBasis)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Processing evidence basis is required'
    }

    def 'an uncertain hosted search preserves unreported usage and cannot subsequently issue a verified answer'() {
        given:
        def exchange = new ExchangeId('original')
        def transport = TransportEvidence.builder().build()
        def outcomeSource = new OriginalObservations(exchange, transport,
            OriginalObservations.Eligibility.UNCERTAIN_ISSUANCE, SearchExecution.UNVERIFIED)
        def processing = new ObservedProcessing.Verified(new ProcessingId('original'), ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def candidate = new ExecutedAnswer.Candidate(new Answer.Text('catalog'))

        when:
        outcomeSource.answered(exchange, candidate, processing, OutcomeFacts.usage())

        then:
        def failure = thrown(IllegalStateException)
        def result = outcomeSource.uncertain()
        verifyAll {
            failure.message == 'Original completion is unavailable'
            result.evidence().searchExecution() == Optional.of(SearchExecution.UNVERIFIED)
            result.evidence().processing() instanceof ObservedProcessing.Unverified
            result.evidence().usage().quantity(Dimension.SEARCH) instanceof Quantity.Unreported
            outcomeSource.owns(result)
        }
    }

    def "a neighboring completion cannot publish an observation even with the same exchange text"() {
        given:
        def exchange = new ExchangeId('original')
        def transport = TransportEvidence.builder().status(200).build()
        def proof = new HandoffEvidence.Proven(exchange, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)
        def sender = new OriginalObservations.Sender()
        def original = sender.received(exchange, exchange, proof, transport)
        def neighbor = sender.received(exchange, exchange, proof, transport)
        def processing = new ObservedProcessing.Verified(new ProcessingId('actual'), ProcessingEvidenceBasis.TRUSTED_RESPONSE)

        when:
        def answered = original.answered(exchange, new ExecutedAnswer.Candidate(new Answer.Text('answer')), processing, OutcomeFacts.usage())
        def uncertain = neighbor.uncertain()

        then:
        original.owns(answered)
        !neighbor.owns(answered)
        !original.owns(uncertain)
        answered.evidence().processing() == processing
        answered.evidence().transport().is(transport)
        uncertain.evidence().processing() instanceof ObservedProcessing.Unverified
    }

    def "a completion refuses an answer for a foreign exchange and still issues nothing"() {
        given:
        def exchange = new ExchangeId('original')
        def proof = new HandoffEvidence.Proven(exchange, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)
        def observations = new OriginalObservations.Sender()
            .received(exchange, exchange, proof, TransportEvidence.builder().status(200).build())
        def processing = new ObservedProcessing.Verified(new ProcessingId('actual'), ProcessingEvidenceBasis.TRUSTED_RESPONSE)

        when:
        observations.answered(new ExchangeId('neighbor'), new ExecutedAnswer.Candidate(new Answer.Text('answer')),
            processing, OutcomeFacts.usage())

        then:
        def refusal = thrown(IllegalStateException)
        def uncertain = observations.uncertain()
        verifyAll {
            refusal.message == 'Original completion is unavailable'
            observations.owns(uncertain)
        }
    }

    def "a completion refuses a second answer after issuing one"() {
        given:
        def exchange = new ExchangeId('original')
        def proof = new HandoffEvidence.Proven(exchange, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)
        def observations = new OriginalObservations.Sender()
            .received(exchange, exchange, proof, TransportEvidence.builder().status(200).build())
        def processing = new ObservedProcessing.Verified(new ProcessingId('actual'), ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def candidate = new ExecutedAnswer.Candidate(new Answer.Text('answer'))
        def first = observations.answered(exchange, candidate, processing, OutcomeFacts.usage())

        when:
        observations.answered(exchange, candidate, processing, OutcomeFacts.usage())

        then:
        def refusal = thrown(IllegalStateException)
        verifyAll {
            refusal.message == 'Original completion is unavailable'
            observations.owns(first)
        }
    }

    def "a completion refuses an uncertain outcome after issuing an answer"() {
        given:
        def exchange = new ExchangeId('original')
        def proof = new HandoffEvidence.Proven(exchange, HandoffBasis.TRUSTED_RESPONSE, Instant.EPOCH)
        def observations = new OriginalObservations.Sender()
            .received(exchange, exchange, proof, TransportEvidence.builder().status(200).build())
        def processing = new ObservedProcessing.Verified(new ProcessingId('actual'), ProcessingEvidenceBasis.TRUSTED_RESPONSE)
        def first = observations.answered(exchange, new ExecutedAnswer.Candidate(new Answer.Text('answer')),
            processing, OutcomeFacts.usage())

        when:
        observations.uncertain()

        then:
        def refusal = thrown(IllegalStateException)
        verifyAll {
            refusal.message == 'Original outcome already issued'
            observations.owns(first)
        }
    }
}
