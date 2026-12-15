package org.libprunus.ai.client

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.InputTokenCountOutcome
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientInputTokenCountIntegrationSpec extends Specification {
    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    private SendOptions options(Map fields = [:]) {
        def builder = SendOptions.builder().window(host.time.original())
        if (fields.attempt) {
            builder.attempt(fields.attempt)
        }
        builder.build()
    }

    def 'a frozen call whose route cannot count is unsupported with no reservation, no request and an unproven hand-off'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def exchange = new ExchangeId('unsupported-count')
        def consumed = new AtomicInteger()
        def attempt = [exchange: { exchange }, consume: { consumed.incrementAndGet(); SendOptions.Start.ALLOW }] as SendOptions.Attempt

        when:
        def result = client.countInputTokens(frozen, options(attempt: attempt))

        then:
        verifyAll {
            result.outcome() == new InputTokenCountOutcome.Unsupported()
            result.exchange() == exchange
            result.path().empty
            result.handoff() instanceof HandoffEvidence.Unproven
            result.lateFirstWrite().toCompletableFuture().get(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS).empty
            consumed.get() == 0
            host.peer.requests().empty
        }
    }

    def 'an unsupported count without a supplied attempt still carries an exchange of its own'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        def previous = client.countInputTokens(frozen, options())

        when:
        def result = client.countInputTokens(frozen, options())

        then:
        verifyAll {
            result.outcome() instanceof InputTokenCountOutcome.Unsupported
            result.exchange() != previous.exchange()
            host.peer.requests().empty
        }
    }

    def 'an unsupported count does not claim the frozen call, which is still sent once'() {
        given:
        def client = host.client()
        def frozen = client.prepare(host.request()).call()
        client.countInputTokens(frozen, options())

        when:
        def sent = client.send(frozen, options())

        then:
        verifyAll {
            sent.outcome() instanceof CallOutcome.Answered
            host.peer.requests()*.body() == [frozen.request().body()]
        }
    }

    def 'a count of a call frozen by another client is refused as the send is and reaches no peer'() {
        given:
        def frozen = host.client().prepare(host.request()).call()
        def other = host.client()

        when:
        other.countInputTokens(frozen, options())

        then:
        thrown(IllegalArgumentException)
        host.peer.requests().empty
    }
}
