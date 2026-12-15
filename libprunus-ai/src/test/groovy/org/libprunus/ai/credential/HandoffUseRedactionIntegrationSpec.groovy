package org.libprunus.ai.credential

import static org.libprunus.ai.credential.fixture.CredentialTestData.model
import static org.libprunus.ai.credential.fixture.CredentialTestData.request

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.credential.CredentialSource
import org.libprunus.core.credential.CredentialSource.CredentialConsumer
import org.libprunus.core.credential.CredentialSource.CredentialUseRequest
import org.libprunus.core.credential.CredentialSource.CredentialUseResult
import spock.lang.Specification

class HandoffUseRedactionIntegrationSpec extends Specification {

    private static final String CALLBACK_ONLY_MARKER = 'synthetic callback-only marker'

    def "a source failure during borrowing exposes only a safe refusal and lends nothing"() {
        given:
        def selected = model('paper-kite-model')
        def attempts = new AtomicInteger()
        def markers = ['synthetic failure message', 'synthetic failure cause', 'synthetic suppressed failure']
        def external = new IllegalStateException(markers[0], new IllegalArgumentException(markers[1]))
        external.addSuppressed(new IllegalArgumentException(markers[2]))
        CredentialSource source = Stub()
        def observed = new AtomicReference<CredentialUseRequest>()
        def retained = new AtomicReference<CredentialConsumer>()
        source.useOnce(_, _) >> { CredentialUseRequest use, CredentialConsumer consumer ->
            observed.set(use)
            retained.set(consumer)
            attempts.incrementAndGet()
            throw external
        }
        def log = RefusalLogCapture.includingCaseWorkers(RuleRefusal)
        int callbacks = 0

        when:
        HandoffUse.send(source, selected, {
            char[] ignored -> callbacks++
        } as CredentialConsumer)

        then:
        noExceptionThrown()
        log.assertRefusal(RefusalRule.SOURCE.label(), 'credential use', *markers)
        def event = log.events.first()
        def rendering = Objects.toString([event: event, arguments: event.argumentArray.toList(),
            request: observed.get(), callback: retained.get(), source: source])
        def exposesFailure = markers.any { marker -> rendering.contains(marker) }
        verifyAll {
            attempts.get() == 1
            callbacks == 0
            observed.get() == request(selected)
            retained.get() != null
            event.formattedMessage == "Refused by ${RefusalRule.SOURCE.label()} (credential use)".toString()
            !exposesFailure
        }

        cleanup:
        log?.close()
    }

    def "a failed lend records one event without the source exception message cause or suppressed text"() {
        given:
        def selected = model('paper-kite-model')
        def markers = ['probe-lend-message', 'probe-lend-cause', 'probe-lend-suppressed']
        def failure = new IllegalStateException(markers[0], new IllegalArgumentException(markers[1]))
        failure.addSuppressed(new IllegalArgumentException(markers[2]))
        CredentialSource source = Stub()
        source.useOnce(_, _) >> { throw failure }
        int callbacks = 0
        def log = new RefusalLogCapture()

        when:
        HandoffUse.send(source, selected,
                { char[] ignored -> callbacks++ } as CredentialConsumer)

        then:
        noExceptionThrown()
        callbacks == 0
        log.assertRefusal(RefusalRule.SOURCE.label(), 'credential use', *markers)

        cleanup:
        log?.close()
    }

    def "#delivery preserves its outcome, clears all delivered material and cannot lend again through a retained callback"() {
        given:
        def selected = model('paper-kite-model')
        def marker = CALLBACK_ONLY_MARKER
        def buffers = [
            first: marker.toCharArray(),
            duplicate: marker.toCharArray(),
            late: marker.toCharArray()
        ]
        def retainedCallback = new AtomicReference<CredentialConsumer>()
        def observedRequest = new AtomicReference<CredentialUseRequest>()
        CredentialSource source = Stub()
        CredentialUseResult outcome
        source.useOnce(_, _) >> { CredentialUseRequest request, CredentialConsumer consumer ->
            observedRequest.set(request)
            retainedCallback.set(consumer)
            outcome = delivery.respond(consumer, buffers)
        }
        int callbacks = 0
        boolean matched = false

        when:
        HandoffUse.send(source, selected, {
            char[] material ->
                callbacks++
                matched = Arrays.equals(material, marker.toCharArray())
        } as CredentialConsumer)
        retainedCallback.get().use(buffers.late)
        def observed = observedRequest.get()
        def rendering = Objects.toString(Map.of(
            'callback', retainedCallback.get(), 'request', observed, 'binding', observed.binding(),
            'result', outcome
        ))
        def exposed = rendering.contains(marker)

        then:
        verifyAll {
            outcome == expected
            callbacks == expectedCallbacks
            matched == matchedMaterial
            cleared(buffers.first) == firstCleared
            cleared(buffers.duplicate) == duplicateCleared
            cleared(buffers.late)
            observed == request(selected)
            !exposed
        }

        where:
        delivery                   || expected                       | expectedCallbacks | matchedMaterial | firstCleared | duplicateCleared
        Delivery.MATCHING          || CredentialUseResult.USED        | 1                 | true            | true         | false
        Delivery.MISSING           || CredentialUseResult.USED        | 0                 | false           | false        | false
        Delivery.MISMATCHED_RESULT || CredentialUseResult.UNAVAILABLE | 1                 | true            | true         | false
        Delivery.REPEATED          || CredentialUseResult.USED        | 1                 | true            | true         | true
    }

    def "a runtime exception in the consumer logs only a safe refusal, clears the loan and cannot lend again through the retained callback"() {
        given:
        def selected = model('paper-kite-model')
        char[] first = CALLBACK_ONLY_MARKER.toCharArray()
        char[] late = CALLBACK_ONLY_MARKER.toCharArray()
        def retained = new AtomicReference<CredentialConsumer>()
        def observed = new AtomicReference<CredentialUseRequest>()
        CredentialSource source = Stub()
        source.useOnce(_, _) >> { CredentialUseRequest request, CredentialConsumer consumer ->
            observed.set(request)
            retained.set(consumer)
            consumer.use(first)
            CredentialUseResult.USED
        }
        def log = new RefusalLogCapture()
        int callbacks = 0
        boolean matched = false

        when:
        try {
            HandoffUse.send(source, selected, {
                char[] material ->
                    callbacks++
                    def text = new String(material)
                    matched = text == CALLBACK_ONLY_MARKER
                    throw new IllegalArgumentException(text)
            } as CredentialConsumer)
        } finally {
            retained.get().use(late)
        }

        then:
        noExceptionThrown()
        log.assertRefusal(RefusalRule.SOURCE.label(), 'credential use', CALLBACK_ONLY_MARKER)
        verifyAll {
            log.events.first().loggerName == RuleRefusal.name
            log.events.first().argumentArray.toList() == [RefusalRule.SOURCE.label(), 'credential use']
            callbacks == 1
            matched
            cleared(first)
            cleared(late)
            observed.get() == request(selected)
            !Objects.toString([callback: retained.get(), request: observed.get(),
                binding: observed.get().binding()]).contains(CALLBACK_ONLY_MARKER)
        }

        cleanup:
        log?.close()
    }

    def "a consumer error propagates by identity after the loan clears and the callback closes"() {
        given:
        def selected = model('paper-kite-model')
        char[] first = CALLBACK_ONLY_MARKER.toCharArray()
        char[] late = CALLBACK_ONLY_MARKER.toCharArray()
        def retained = new AtomicReference<CredentialConsumer>()
        def error = new AssertionError('Synthetic consumer error')
        CredentialSource source = Stub()
        source.useOnce(_, _) >> { CredentialUseRequest ignored, CredentialConsumer callback ->
            retained.set(callback)
            callback.use(first)
            CredentialUseResult.USED
        }
        def log = new RefusalLogCapture()
        int callbacks = 0
        boolean matched = false

        when:
        try {
            HandoffUse.send(source, selected, {
                char[] material ->
                    callbacks++
                    matched = new String(material) == CALLBACK_ONLY_MARKER
                    throw error
            } as CredentialConsumer)
        } finally {
            retained.get().use(late)
        }

        then:
        def propagated = thrown(AssertionError)
        verifyAll {
            propagated.is(error)
            callbacks == 1
            matched
            cleared(first)
            cleared(late)
            log.events.isEmpty()
        }

        cleanup:
        log?.close()
    }

    private static boolean cleared(char[] buffer) {
        Arrays.equals(buffer, new char[buffer.length])
    }

    private enum Delivery {
        MATCHING, MISSING, MISMATCHED_RESULT, REPEATED

        CredentialUseResult respond(CredentialConsumer consumer, Map<String, char[]> buffers) {
            switch (this) {
                case MISSING:
                    return CredentialUseResult.USED
                case MATCHING:
                    consumer.use(buffers.first)
                    return CredentialUseResult.USED
                case MISMATCHED_RESULT:
                    consumer.use(buffers.first)
                    return CredentialUseResult.UNAVAILABLE
                case REPEATED:
                    consumer.use(buffers.first)
                    consumer.use(buffers.duplicate)
                    return CredentialUseResult.USED
            }
            throw new AssertionError(this)
        }
    }
}
