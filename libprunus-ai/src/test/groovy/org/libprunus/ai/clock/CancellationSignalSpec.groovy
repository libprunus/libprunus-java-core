package org.libprunus.ai.clock

import spock.lang.Specification

class CancellationSignalSpec extends Specification {

    def "the cancellation signal for none reports that it has not been cancelled"() {
        given:
        def signal = CancellationSignal.none()

        when:
        boolean cancelled = signal.cancelled()

        then:
        !cancelled
    }

    def "registering an action with none never invokes it and the registration closes twice without throwing"() {
        given:
        def signal = CancellationSignal.none()
        int invocations = 0
        Runnable action = { invocations++ } as Runnable

        when:
        def registration = signal.onCancel(action)
        registration.close()
        registration.close()

        then:
        noExceptionThrown()
        invocations == 0
    }

    def "registering a null action with none refuses it and leaves the signal uncancelled"() {
        given:
        def signal = CancellationSignal.none()
        Runnable missingAction = null

        when:
        signal.onCancel(missingAction)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Cancellation action is required'
        verifyAll {
            !signal.cancelled()
        }
    }

    def "closing a live signal registration keeps the action out of a later cancellation"() {
        given:
        def source = CancellationSource.create()
        int closedCalls = 0
        int retainedCalls = 0
        def closed = source.signal().onCancel { closedCalls++ }
        def retained = source.signal().onCancel { retainedCalls++ }

        when:
        closed.close()
        closed.close()
        source.cancel()

        then:
        verifyAll {
            source.signal().cancelled()
            closedCalls == 0
            retainedCalls == 1
        }

        cleanup:
        closed?.close()
        retained?.close()
    }
}
