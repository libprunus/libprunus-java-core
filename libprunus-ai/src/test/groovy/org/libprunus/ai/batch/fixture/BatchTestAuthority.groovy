package org.libprunus.ai.batch.fixture

import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.WATCHDOG

import java.time.Clock
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.batch.*

final class BatchTestAuthority implements BatchAttemptAuthority, BatchReadAuthority {
    private final Clock clock
    private final Map<List, BatchAttempt> sent = [:]
    private final Set<List> creations = [] as Set
    private final Map<BatchAcceptance, AcceptanceTiming> acceptedTimes = [:]
    private final Map<ReadPermitId, BatchRead> reservations = [:]
    final AtomicInteger consumeCalls = new AtomicInteger()
    final AtomicInteger startCalls = new AtomicInteger()
    final AtomicInteger acceptanceCalls = new AtomicInteger()
    volatile Closure<Optional<BatchAttemptAuthority.DeletionHandoff>> delete = { object, exchange -> Optional.empty() }
    volatile BatchAttemptClaim refusal
    volatile BatchRead boundRead
    volatile Runnable afterSentCommit = {}
    volatile BatchReadStart readRefusal
    volatile boolean loseSentAcknowledgement
    volatile boolean loseReadAcknowledgement
    volatile boolean loseAcceptanceAcknowledgement
    volatile Closure<BatchAttemptAuthority.Reading> readAttempt
    volatile Closure<BatchAcceptanceReading> readAcceptance
    volatile CyclicBarrier consumeBarrier
    volatile CyclicBarrier readBarrier

    BatchTestAuthority(Clock clock) {
        this.clock = clock
    }

    @Override
    Optional<BatchAttemptAuthority.DeletionHandoff> consumeDeletion(BatchObject object, org.libprunus.ai.identity.ExchangeId exchange) {
        delete(object, exchange)
    }

    @Override
    BatchAttemptClaim consume(BatchAttempt attempt) {
        consumeCalls.incrementAndGet()
        await(consumeBarrier)
        synchronized (this) {
            if (refusal != null) {
                return refusal
            }
            def stage = attempt.original()
            def key = [stage.destination().account(), stage.stage()]
            def logical = [stage.destination().account(), attempt.batch()]
            if (sent.containsKey(key) || (stage.kind() == BatchStageKind.FILE_CREATION && !creations.add(logical))) {
                return BatchAttemptClaim.CLOSED
            }
            sent.put(key, attempt)
            afterSentCommit.run()
            return loseSentAcknowledgement ? BatchAttemptClaim.UNAVAILABLE : BatchAttemptClaim.CONSUMED
        }
    }

    @Override
    synchronized BatchAttemptAuthority.Reading read(OriginalBatchStage original) {
        if (readAttempt != null) {
            return readAttempt.call(original)
        }
        def attempt = sent.get([original.destination().account(), original.stage()])
        if (attempt == null) {
            return new BatchAttemptAuthority.Reading.NotHandedOff(Optional.empty())
        }
        attempt.original() == original ? new BatchAttemptAuthority.Reading.Sent(attempt) :
            new BatchAttemptAuthority.Reading.Unavailable()
    }

    synchronized List<BatchAttempt> committedWrites() {
        List.copyOf(sent.values())
    }

    synchronized List<BatchRead> committedReads() {
        List.copyOf(reservations.values())
    }

    @Override
    synchronized BatchAcceptanceReading recordAccepted(BatchAcceptance acceptance) {
        acceptanceCalls.incrementAndGet()
        def timing = acceptedTimes.computeIfAbsent(acceptance) {
            def now = clock.instant()
            AcceptanceTiming.builder().acceptedAt(now).resultDeadline(now.plus(acceptance.resultWindow())).build()
        }
        loseAcceptanceAcknowledgement ? new BatchAcceptanceReading.Unavailable() :
            new BatchAcceptanceReading.Recorded(timing)
    }

    @Override
    synchronized BatchAcceptanceReading accepted(BatchAcceptance acceptance) {
        if (readAcceptance != null) {
            return readAcceptance.call(acceptance)
        }
        def timing = acceptedTimes.get(acceptance)
        timing == null ? new BatchAcceptanceReading.Unavailable() : new BatchAcceptanceReading.Recorded(timing)
    }

    @Override
    BatchReadStart start(BatchRead request) {
        startCalls.incrementAndGet()
        await(readBarrier)
        synchronized (this) {
            if (readRefusal != null) {
                return readRefusal
            }
            if (boundRead != null && !sameReadBinding(boundRead, request)) {
                return BatchReadStart.CLOSED
            }
            if (reservations.putIfAbsent(request.reserved().permit(), request) != null) {
                return BatchReadStart.CLOSED
            }
            return loseReadAcknowledgement ? BatchReadStart.INDETERMINATE : BatchReadStart.STARTED
        }
    }

    private static boolean sameReadBinding(BatchRead original, BatchRead current) {
        def first = original.reserved()
        def next = current.reserved()
        original.batch().creation() == current.batch().creation() &&
            original.batch().id() == current.batch().id() &&
            original.object() == current.object() &&
            original.checkpoint().recordsRead() == current.checkpoint().recordsRead() &&
            original.checkpoint().verifiedPrefix() == current.checkpoint().verifiedPrefix() &&
            original.resultDeadline() == current.resultDeadline() &&
            first.attempt() == next.attempt() && first.permit() == next.permit() &&
            first.fence() == next.fence() && first.limit() == next.limit()
    }

    private static void await(CyclicBarrier barrier) {
        if (barrier != null) {
            barrier.await(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS)
        }
    }
}
