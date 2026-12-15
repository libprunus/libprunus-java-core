package org.libprunus.ai.outcome

import java.time.Instant
import org.libprunus.ai.identity.ExchangeId
import spock.lang.Specification

class HandoffEvidenceSpec extends Specification {

    private static final Instant OBSERVED = Instant.parse('1994-11-06T08:49:36Z')

    def "original first-write and response handoff facts retain their independent basis exchange and observation time"() {
        given:
        def original = new ExchangeId('exchange-original')
        def other = new ExchangeId('exchange-other')

        when:
        def firstWrite = new HandoffEvidence.Proven(original, HandoffBasis.VERIFIED_FIRST_WRITE, OBSERVED)
        def terminal = new HandoffEvidence.Proven(original, HandoffBasis.TRUSTED_RESPONSE, OBSERVED.plusSeconds(1))
        def otherExchange = new HandoffEvidence.Proven(other, HandoffBasis.TRUSTED_RESPONSE, terminal.observedAt())

        then:
        verifyAll {
            [firstWrite.exchange(), terminal.exchange(), otherExchange.exchange()] == [original, original, other]
            [firstWrite.basis(), terminal.basis()] == [HandoffBasis.VERIFIED_FIRST_WRITE, HandoffBasis.TRUSTED_RESPONSE]
            [firstWrite.observedAt(), terminal.observedAt()] == [OBSERVED, OBSERVED.plusSeconds(1)]
            terminal != firstWrite
            terminal != otherExchange
            !(new HandoffEvidence.Unproven() instanceof HandoffEvidence.Proven)
        }
    }
}
