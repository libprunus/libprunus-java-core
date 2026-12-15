package org.libprunus.ai.routing

import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.routing.fixture.RoutingTestData.firstWriteFact

import java.time.Instant
import org.libprunus.ai.identity.ExchangeId
import spock.lang.Specification

class FirstWriteFactSpec extends Specification {

    def "a first-write fact preserves the exact exchange, destination and observed instant"() {
        given:
        def exchange = new ExchangeId('reed-boat-exchange')
        def target = destination()
        def observedAt = Instant.EPOCH.plusNanos(1)

        when:
        def fact = firstWriteFact([exchange: exchange, destination: target, observedAt: observedAt])

        then:
        verifyAll {
            fact.exchange() == exchange
            fact.destination() == target
            fact.observedAt() == observedAt
        }
    }

    def "a first-write fact requires #missing and issues no partial observation"() {
        when:
        firstWriteFact([(missing): null])

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'First-write fact fields are required'
        }

        where:
        missing << FirstWriteFact.recordComponents.collect { it.name }
    }
}
