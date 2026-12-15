package org.libprunus.ai.credential

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.credential.fixture.FixtureWorkers.usingWorkers
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitResult
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitSignal
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE

import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.libprunus.ai.credential.fixture.CredentialFixture
import org.libprunus.ai.credential.fixture.FixtureWorkers
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseRequest
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HandoffUseBorrowIntegrationSpec extends Specification {

    def "a borrow supplies matching material once and clears it before returning"() {
        given:
        def selected = model('paper-kite-model')
        char[] expected = 'synthetic borrow material'.toCharArray()
        def fixture = CredentialFixture.create()
        fixture.install(selected.text(), expected)
        CredentialUseResult loan
        CredentialSource source = Stub()
        source.useOnce(request(selected), _) >> { CredentialUseRequest use, CredentialConsumer consumer ->
            loan = fixture.source().useOnce(use, consumer)
        }
        int callbacks = 0
        boolean matched = false
        def received = new AtomicReference<char[]>()

        when:
        HandoffUse.send(source, selected, {
            char[] material ->
                callbacks++
                matched = Arrays.equals(material, expected)
                received.set(material)
        } as CredentialConsumer)

        then:
        verifyAll {
            loan == CredentialUseResult.USED
            callbacks == 1
            matched
            isCleared(received.get())
        }
    }

    def "#reply handles supplied buffers according to the callback outcome with #callbacksExpected consumer invocations"() {
        given:
        def selected = model('paper-kite-model')
        Map<String, char[]> buffers = [
            first: 'synthetic first loan'.toCharArray(), second: 'synthetic second loan'.toCharArray()
        ]
        CredentialSource source = Mock()
        int callbacks = 0

        when:
        HandoffUse.send(source, selected, {
            char[] ignored -> callbacks++
        } as CredentialConsumer)

        then:
        verifyAll {
            callbacks == callbacksExpected
            isCleared(buffers.first) == firstCleared
            isCleared(buffers.second) == secondCleared
        }
        1 * source.useOnce(request(selected), _) >> {
            CredentialUseRequest request, CredentialConsumer consumer -> respond(reply, consumer, buffers)
        }
        0 * source.useOnce(_, _)

        where:
        reply                              || callbacksExpected | firstCleared | secondCleared
        LoanReply.NO_CALLBACK              || 0                 | false        | false
        LoanReply.DUPLICATE_CALLBACK       || 1                 | true         | true
        LoanReply.CALLBACK_ON_OTHER_THREAD || 0                 | true         | false
        LoanReply.UNAVAILABLE_AFTER_LOAN   || 1                 | true         | false
        LoanReply.THROWS_AFTER_LOAN        || 1                 | true         | false
    }

    def "a consumer failure clears the loan and exposes none of the borrowed text in the throwable graph"() {
        given:
        def selected = model('paper-kite-model')
        char[] buffer = PROBE.toCharArray()
        def source = lending(buffer)
        def log = new RefusalLogCapture()
        int callbacks = 0
        boolean matched = false

        when:
        HandoffUse.send(source, selected, {
            char[] material ->
                callbacks++
                def text = new String(material)
                matched = text == PROBE
                def cause = new IllegalArgumentException(text, new IllegalArgumentException(text))
                cause.addSuppressed(new IllegalStateException(text))
                def original = new IllegalStateException(text, cause)
                original.addSuppressed(new IllegalArgumentException(text))
                throw original
        } as CredentialConsumer)

        then:
        noExceptionThrown()
        log.assertRefusal(RefusalRule.SOURCE.label(), 'credential use', PROBE)
        verifyAll {
            log.events.first().loggerName == RuleRefusal.name
            callbacks == 1
            matched
            isCleared(buffer)
        }

        cleanup:
        log?.close()
    }

    def "a worker clears its buffer after the held consumer returns"() {
        given:
        def selected = model('paper-kite-model')
        char[] buffer = 'synthetic provisional loan'.toCharArray()
        def source = lending(buffer)
        def insideCallback = new CountDownLatch(1)
        def callbacks = new AtomicInteger()

        when:
        usingWorkers { workers ->
            def resume = workers.releaseOnClose()
            def borrower = workers.start('hold-provisional-loan', {
                HandoffUse.send(source, selected, {
                    char[] ignored ->
                        callbacks.incrementAndGet()
                        insideCallback.countDown()
                        awaitSignal(resume, 'permission to leave the consumer')
                } as CredentialConsumer)
            } as Callable)
            awaitSignal(insideCallback, 'authorization entering the consumer')
            resume.countDown()
            result(borrower)
        }

        then:
        verifyAll {
            callbacks.get() == 1
            isCleared(buffer)
        }
    }

    def "a retained callback cannot invoke the consumer after the borrow and clears its late buffer"() {
        given:
        def selected = model('paper-kite-model')
        def retained = new AtomicReference<CredentialConsumer>()
        char[] lateBuffer = 'synthetic late loan'.toCharArray()
        CredentialSource source = Stub()
        source.useOnce(_, _) >> { CredentialUseRequest request, CredentialConsumer consumer ->
            retained.set(consumer)
            CredentialUseResult.USED
        }
        int callbacks = 0

        when:
        HandoffUse.send(source, selected, {
            char[] ignored -> callbacks++
        } as CredentialConsumer)
        retained.get().use(lateBuffer)

        then:
        verifyAll {
            callbacks == 0
            isCleared(lateBuffer)
        }
    }

    def "handoff follows preparation inside the synchronous loan on #transition"() {
        given:
        def selected = model('paper-kite-model')
        char[] buffer = 'local-prepared-authorization'.toCharArray()
        def prepared = new CompletableFuture<Void>()
        def mayHandoff = new CountDownLatch(1)
        def handoffs = new AtomicInteger()
        CredentialSource source = Stub()
        source.useOnce(_, _) >> { CredentialUseRequest request, CredentialConsumer consumer ->
            consumer.use(buffer)
            sourceResult
        }
        CredentialConsumer use = { char[] ignored ->
            prepared.complete(null)
            awaitSignal(mayHandoff, 'permission to complete preparation')
            handoffs.incrementAndGet()
        } as CredentialConsumer
        def workers = new FixtureWorkers()
        def completed = new CompletableFuture<Void>()

        when:
        def pending = workers.start('credential-handoff', {
            try {
                HandoffUse.send(source, selected, use)
                completed.complete(null)
                return null
            } catch (Throwable failure) {
                completed.completeExceptionally(failure)
                throw failure
            }
        } as Callable<Void>)
        awaitResult(CompletableFuture.anyOf(prepared, completed), 'preparation or early handoff completion')
        boolean preparedBeforeClaim = prepared.isDone() && handoffs.get() == 0
        mayHandoff.countDown()
        awaitResult(pending, 'handoff completion')

        then:
        verifyAll {
            preparedBeforeClaim
            handoffs.get() == handoffCount
            isCleared(buffer)
        }

        cleanup:
        mayHandoff?.countDown()
        workers?.close()

        where:
        transition                  | sourceResult                    || handoffCount
        'agreement'                 | CredentialUseResult.USED        || 1
        'refusal after consumption' | CredentialUseResult.UNAVAILABLE || 1
    }

    private CredentialSource lending(char[] buffer) {
        CredentialSource source = Stub()
        source.useOnce(_, _) >> { CredentialUseRequest request, CredentialConsumer consumer ->
            consumer.use(buffer)
            CredentialUseResult.USED
        }
        source
    }

    private static CredentialUseResult respond(
        LoanReply reply, CredentialConsumer consumer, Map<String, char[]> buffers
    ) {
        switch (reply) {
            case LoanReply.NO_CALLBACK:
                return CredentialUseResult.USED
            case LoanReply.DUPLICATE_CALLBACK:
                consumer.use(buffers.first)
                consumer.use(buffers.second)
                return CredentialUseResult.USED
            case LoanReply.CALLBACK_ON_OTHER_THREAD:
                usingWorkers { workers ->
                    result(workers.start('foreign-credential-callback', {
                        consumer.use(buffers.first)
                        return null
                    } as Callable))
                }
                return CredentialUseResult.USED
            case LoanReply.UNAVAILABLE_AFTER_LOAN:
                consumer.use(buffers.first)
                return CredentialUseResult.UNAVAILABLE
            case LoanReply.THROWS_AFTER_LOAN:
                consumer.use(buffers.first)
                throw new IllegalStateException('Synthetic source failure after loan')
        }
        throw new AssertionError(reply)
    }

    private static boolean isCleared(char[] buffer) {
        buffer != null && buffer.length > 0 && Arrays.equals(buffer, new char[buffer.length])
    }

    private enum LoanReply {
        NO_CALLBACK, DUPLICATE_CALLBACK, CALLBACK_ON_OTHER_THREAD, UNAVAILABLE_AFTER_LOAN, THROWS_AFTER_LOAN
    }
}
