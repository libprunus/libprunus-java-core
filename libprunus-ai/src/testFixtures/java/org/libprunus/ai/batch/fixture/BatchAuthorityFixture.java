package org.libprunus.ai.batch.fixture;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import org.libprunus.ai.batch.AcceptanceTiming;
import org.libprunus.ai.batch.BatchAcceptance;
import org.libprunus.ai.batch.BatchAcceptanceReading;
import org.libprunus.ai.batch.BatchAttempt;
import org.libprunus.ai.batch.BatchAttemptAuthority;
import org.libprunus.ai.batch.BatchAttemptClaim;
import org.libprunus.ai.batch.BatchObject;
import org.libprunus.ai.batch.BatchRead;
import org.libprunus.ai.batch.BatchReadAuthority;
import org.libprunus.ai.batch.BatchReadStart;
import org.libprunus.ai.batch.BatchStageKind;
import org.libprunus.ai.batch.OriginalBatchStage;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.core.bytes.Bytes;

/** In-memory authorities that commit each original attempt once and hand a deletion out only when scripted. */
public final class BatchAuthorityFixture implements BatchAttemptAuthority, BatchReadAuthority {

    private final Clock clock;
    private final Map<List<Object>, BatchAttempt> sent = new HashMap<>();
    private final Set<List<Object>> creations = new HashSet<>();
    private final Map<BatchAcceptance, AcceptanceTiming> acceptedTimes = new HashMap<>();
    private final List<BatchRead> reads = new ArrayList<>();
    private final AtomicInteger deletionClaims = new AtomicInteger();
    private volatile BiFunction<BatchObject, ExchangeId, Optional<DeletionHandoff>> deletion =
            (object, exchange) -> Optional.empty();

    public BatchAuthorityFixture(Clock clock) {
        this.clock = clock;
    }

    /** Scripts what each deletion claim returns; the default refuses every claim. */
    public void deletion(BiFunction<BatchObject, ExchangeId, Optional<DeletionHandoff>> script) {
        deletion = script;
    }

    /** Hands out exactly the committed deletion for the object, confirming absence through the given verdict. */
    public static DeletionHandoff handoff(BatchObject object, ExchangeId exchange, Predicate<Bytes> verdict) {
        return new DeletionHandoff() {
            @Override
            public BatchObject object() {
                return object;
            }

            @Override
            public ExchangeId exchange() {
                return exchange;
            }

            @Override
            public boolean confirmAbsence(Bytes evidence) {
                return verdict.test(evidence);
            }
        };
    }

    public int deletionClaims() {
        return deletionClaims.get();
    }

    public synchronized List<BatchAttempt> committedWrites() {
        return List.copyOf(sent.values());
    }

    public synchronized List<BatchRead> committedReads() {
        return List.copyOf(reads);
    }

    @Override
    public Optional<DeletionHandoff> consumeDeletion(BatchObject object, ExchangeId exchange) {
        deletionClaims.incrementAndGet();
        return deletion.apply(object, exchange);
    }

    @Override
    public synchronized BatchAttemptClaim consume(BatchAttempt attempt) {
        var stage = attempt.original();
        var key = List.<Object>of(stage.destination().account(), stage.stage());
        var logical = List.<Object>of(stage.destination().account(), attempt.batch());
        if (sent.containsKey(key) || stage.kind() == BatchStageKind.FILE_CREATION && !creations.add(logical)) {
            return BatchAttemptClaim.CLOSED;
        }
        sent.put(key, attempt);
        return BatchAttemptClaim.CONSUMED;
    }

    @Override
    public synchronized Reading read(OriginalBatchStage original) {
        var attempt = sent.get(List.<Object>of(original.destination().account(), original.stage()));
        if (attempt == null) {
            return new Reading.NotHandedOff(Optional.empty());
        }
        return attempt.original().equals(original) ? new Reading.Sent(attempt) : new Reading.Unavailable();
    }

    @Override
    public synchronized BatchAcceptanceReading recordAccepted(BatchAcceptance acceptance) {
        var timing = acceptedTimes.computeIfAbsent(acceptance, key -> {
            var now = clock.instant();
            return AcceptanceTiming.builder()
                    .acceptedAt(now)
                    .resultDeadline(now.plus(key.resultWindow()))
                    .build();
        });
        return new BatchAcceptanceReading.Recorded(timing);
    }

    @Override
    public synchronized BatchAcceptanceReading accepted(BatchAcceptance acceptance) {
        var timing = acceptedTimes.get(acceptance);
        return timing == null ? new BatchAcceptanceReading.Unavailable() : new BatchAcceptanceReading.Recorded(timing);
    }

    @Override
    public synchronized BatchReadStart start(BatchRead request) {
        for (var started : reads) {
            if (started.reserved().permit().equals(request.reserved().permit())) {
                return BatchReadStart.CLOSED;
            }
        }
        reads.add(request);
        return BatchReadStart.STARTED;
    }
}
