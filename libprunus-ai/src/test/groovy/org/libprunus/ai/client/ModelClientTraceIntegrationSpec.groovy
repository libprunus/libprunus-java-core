package org.libprunus.ai.client

import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportConfiguration
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientTraceIntegrationSpec extends Specification {
    private enum Propagation { ABSENT, EMPTY, PARENT_ONLY, PARENT_AND_STATE }

    private static final String FIRST_PARENT = '00-0123456789abcdef0123456789abcdef-0123456789abcdef-01'
    private static final String SECOND_PARENT = '00-fedcba9876543210fedcba9876543210-fedcba9876543210-01'
    private static final String STATE = 'local=handoff'

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'the installed trace source decides which propagation headers the submitted request carries when it is #propagation'() {
        given:
        def asked = []
        def builder = host.builder()
        switch (propagation) {
            case Propagation.ABSENT -> { }
            case Propagation.EMPTY -> builder.traceContextSource({ exchange -> asked << exchange; Optional.empty() } as TransportConfiguration.TraceContextSource)
            case Propagation.PARENT_ONLY -> builder.traceContextSource({ exchange -> asked << exchange; Optional.of(trace(FIRST_PARENT, null)) } as TransportConfiguration.TraceContextSource)
            case Propagation.PARENT_AND_STATE -> builder.traceContextSource({ exchange -> asked << exchange; Optional.of(trace(FIRST_PARENT, STATE)) } as TransportConfiguration.TraceContextSource)
        }
        def client = host.open(builder)
        def frozen = client.prepare(host.request()).call()
        def exchange = new ExchangeId('traced-exchange')

        when:
        def result = client.send(frozen, options(exchange))

        then:
        def wire = host.peer.requests().find()
        verifyAll {
            result.outcome() instanceof CallOutcome.Answered
            host.peer.requests().size() == 1
            wire?.values('traceparent') == traceparent
            wire?.values('tracestate') == tracestate
            wire?.values('baggage')?.empty
            frozen.request().headers().empty
            asked == (consulted ? [exchange] : [])
        }

        where:
        propagation                  || traceparent    | tracestate | consulted
        Propagation.ABSENT           || []             | []         | false
        Propagation.EMPTY            || []             | []         | true
        Propagation.PARENT_ONLY      || [FIRST_PARENT] | []         | true
        Propagation.PARENT_AND_STATE || [FIRST_PARENT] | [STATE]    | true
    }

    def 'each exchange carries the trace its own identifier maps to and no other'() {
        given:
        def traces = [(new ExchangeId('first-exchange')): trace(FIRST_PARENT, STATE), (new ExchangeId('second-exchange')): trace(SECOND_PARENT, null)]
        def client = host.open(host.builder().traceContextSource({ exchange -> Optional.ofNullable(traces[exchange]) } as TransportConfiguration.TraceContextSource))
        def firstFrozen = client.prepare(host.request()).call()
        def secondFrozen = client.prepare(host.request()).call()

        when:
        client.send(firstFrozen, options(new ExchangeId('first-exchange')))
        client.send(secondFrozen, options(new ExchangeId('second-exchange')))

        then:
        def wires = host.peer.requests()
        verifyAll {
            wires.size() == 2
            wires*.values('traceparent') == [[FIRST_PARENT], [SECOND_PARENT]]
            wires*.values('tracestate') == [[STATE], []]
            firstFrozen.request().headers().empty
            secondFrozen.request().headers().empty
        }
    }

    def 'a trace that exceeds the header bound installed on the client stops the exchange before any byte is written when it is #position'() {
        given:
        def bounds = ConstructionBounds.builder().headerFieldBytes(FIRST_PARENT.length() + boundOffset).build()
        def client = host.open(host.builder(bounds: bounds).traceContextSource({ exchange -> Optional.of(trace(FIRST_PARENT, STATE)) } as TransportConfiguration.TraceContextSource))

        when:
        def result = client.send(client.prepare(host.request()).call(), options(new ExchangeId('bounded-exchange')))

        then:
        def wire = host.peer.requests().find()
        verifyAll {
            (result.outcome() instanceof CallOutcome.Answered) == delivered
            (result.outcome() == new CallOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION)) == !delivered
            host.peer.requests().size() == (delivered ? 1 : 0)
            wire?.values('traceparent') == (delivered ? [FIRST_PARENT] : null)
            if (!delivered) {
                result.handoff() instanceof HandoffEvidence.Unproven
            }
        }

        where:
        position            | boundOffset || delivered
        'exactly at it'     | 0           || true
        'one byte above it' | -1          || false
    }

    private SendOptions options(ExchangeId exchange) {
        def attempt = [exchange: { exchange }, consume: { SendOptions.Start.ALLOW }] as SendOptions.Attempt
        SendOptions.builder().window(host.time.original()).attempt(attempt).build()
    }

    private static TransportConfiguration.TraceContext trace(String parent, String state) {
        def builder = TransportConfiguration.TraceContext.builder(ConstructionBounds.PROFILE).traceparent(parent)
        if (state != null) {
            builder.tracestate(state)
        }
        builder.build()
    }
}
