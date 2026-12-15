package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.outcome.HandoffEvidence;

sealed interface BatchPhase {

    static BatchWriteResult completed(FrozenBatchStage stage, BatchAttempt attempt, BatchWriteResult observed) {
        var ready = switch (stage) {
            case FrozenBatchStage.Upload upload -> new UploadReady(upload);
            case FrozenBatchStage.FileCreation creation -> new CreationReady(creation);
        };
        check(bound(observed.handoff(), attempt));
        return switch (observed.outcome()) {
            case BatchSubmission.NotStarted ignored -> ((WriteStopped) advance(ready, new Stopped(observed))).result();
            case BatchSubmission.StoppedBeforeHandoff ignored ->
                ((WriteStopped) advance(ready, new Stopped(observed))).result();
            case BatchSubmission.Redirected ignored ->
                ((WriteStopped) advance(advance(ready, new Sent(attempt)), new Stopped(observed))).result();
            case BatchSubmission.Refused ignored ->
                ((WriteStopped) advance(advance(ready, new Sent(attempt)), new Stopped(observed))).result();
            case BatchSubmission.TurnedAway refusal -> {
                var phase = (ConfirmedNonexecution)
                        advance(advance(ready, new Sent(attempt)), new TemporarilyRefused(refusal, observed.handoff()));
                yield new BatchWriteResult(phase.outcome(), phase.handoff());
            }
            case BatchSubmission.Uncertain ignored ->
                unresolved(attempt, observed).result();
            case BatchSubmission.Accepted accepted ->
                new BatchWriteResult(
                        accepted(advance(ready, new Sent(attempt)), accepted.object()), observed.handoff());
        };
    }

    static Unresolved unresolved(BatchAttempt attempt, BatchWriteResult result) {
        return switch (attempt.original().kind()) {
            case UPLOAD -> new UploadUnresolved(attempt, result);
            case FILE_CREATION -> new CreationUnresolved(attempt, result);
        };
    }

    static BatchPhase sent(BatchAttempt attempt) {
        return switch (attempt.original().kind()) {
            case UPLOAD -> new UploadSubmitted(attempt);
            case FILE_CREATION -> new CreationSubmitted(attempt);
        };
    }

    static BatchSubmission.Accepted accepted(BatchPhase phase, BatchAcceptedObject verified) {
        return switch (verified) {
            case BatchAcceptedObject.File upload -> {
                var next = (VerifiedFile) advance(phase, new VerifiedUpload(upload.file()));
                yield new BatchSubmission.Accepted(new BatchAcceptedObject.File(next.file()));
            }
            case BatchAcceptedObject.Container container -> {
                var next = (Accepted) advance(phase, new RecordedAcceptance(container.batch()));
                yield new BatchSubmission.Accepted(new BatchAcceptedObject.Container(next.batch()));
            }
        };
    }

    static BatchPhase advance(BatchPhase current, Event event) {
        return switch (current) {
            case ManifestPending pending ->
                switch (event) {
                    case PreparedUpload prepared -> {
                        check(pending.request
                                        .id()
                                        .equals(prepared.stage
                                                .fields()
                                                .manifest()
                                                .id())
                                && pending.request
                                        .stage()
                                        .equals(prepared.stage
                                                .fields()
                                                .original()
                                                .stage()));
                        yield new UploadReady(prepared.stage);
                    }
                    case PreparationFailed failed -> new PreparationRefused(failed.refusal);
                    default -> throw invalid();
                };
            case VerifiedFile file ->
                switch (event) {
                    case PreparedCreation prepared -> {
                        prepared.stage.fields().original().requireCreationFrom(file.file);
                        check(prepared.stage
                                .file()
                                .submissionProof()
                                .exchange()
                                .equals(file.file.submissionProof().exchange()));
                        yield new CreationReady(prepared.stage);
                    }
                    case CreationPreparationFailed ignored -> file;
                    default -> throw invalid();
                };
            case UploadReady ready -> ready(ready.stage, event);
            case CreationReady ready -> ready(ready.stage, event);
            case UploadSubmitted written -> submitted(written.attempt, event);
            case CreationSubmitted written -> submitted(written.attempt, event);
            case UploadUnresolved unresolved -> resolve(unresolved, unresolved.attempt, event);
            case CreationUnresolved unresolved -> resolve(unresolved, unresolved.attempt, event);
            case Accepted accepted ->
                switch (event) {
                    case StatusObserved observed -> {
                        if (observed.status instanceof BatchStatus.Ready ready) {
                            for (var object : ready.objects()) {
                                check(object.original().equals(accepted.batch.creation()));
                            }
                        }
                        yield new Observed(accepted.batch, observed.status);
                    }
                    case ReadStarted started -> {
                        check(accepted.batch
                                        .creation()
                                        .equals(started.request.batch().creation())
                                && accepted.batch
                                        .id()
                                        .equals(started.request.batch().id()));
                        yield new Reading(started.request);
                    }
                    default -> throw invalid();
                };
            case Reading reading
            when event instanceof ReadFinished finished -> {
                Optional<RetrievalPage> page = switch (finished.result) {
                    case BatchRetrieval.Ended ended -> Optional.of(ended.page());
                    case BatchRetrieval.Page continued -> Optional.of(continued.page());
                    case BatchRetrieval.Interrupted interrupted -> Optional.of(interrupted.page());
                    case BatchRetrieval.BudgetExhausted exhausted -> Optional.of(exhausted.page());
                    case BatchRetrieval.Unavailable ignored -> Optional.empty();
                    case BatchRetrieval.Redirected ignored -> Optional.empty();
                };
                page.ifPresent(value ->
                        check(reading.request.object().equals(value.checkpoint().object())));
                yield new ReadComplete(finished.result);
            }
            case Observed ignored -> throw invalid();
            case ReadComplete ignored -> throw invalid();
            case Reading ignored -> throw invalid();
            case PreparationRefused ignored -> throw invalid();
            case WriteStopped ignored -> throw invalid();
            case ConfirmedNonexecution ignored -> throw invalid();
        };
    }

    private static BatchPhase ready(FrozenBatchStage stage, Event event) {
        BatchStageFields fields = BatchStageFields.of(stage);
        OriginalBatchStage original = fields.original();
        return switch (event) {
            case Sent sent -> {
                check(sent.attempt.original().equals(original)
                        && sent.attempt.batch().equals(fields.manifest().id())
                        && sent.attempt.frozenDigest().equals(fields.requestDigest()));
                if (stage instanceof FrozenBatchStage.FileCreation creation) {
                    check(sent.attempt
                            .originalUpload()
                            .filter(creation.file()::equals)
                            .isPresent());
                }
                yield sent(sent.attempt);
            }
            case Stopped stopped
            when stopped.result.handoff() instanceof HandoffEvidence.Unproven ->
                new WriteStopped(original, stopped.result);
            default -> throw invalid();
        };
    }

    private static BatchPhase submitted(BatchAttempt attempt, Event event) {
        return switch (event) {
            case Stopped stopped -> {
                check(bound(stopped.result.handoff(), attempt));
                yield new WriteStopped(attempt.original(), stopped.result);
            }
            case TemporarilyRefused refused -> {
                check(refused.handoff instanceof HandoffEvidence.Proven && bound(refused.handoff, attempt));
                yield new ConfirmedNonexecution(attempt, refused.outcome, refused.handoff);
            }
            default -> resolved(attempt, event);
        };
    }

    private static BatchPhase resolve(BatchPhase current, BatchAttempt attempt, Event event) {
        return switch (event) {
            case LookupUnresolved lookup
            when lookup.result instanceof BatchLookup.Uncertain || lookup.result instanceof BatchLookup.Redirected ->
                current;
            case ProvedNonhandoff proof -> {
                check(proof.proof
                        .attempt()
                        .filter(value -> value.original().equals(attempt.original())
                                && value.exchange().equals(attempt.exchange())
                                && value.frozenDigest().equals(attempt.frozenDigest()))
                        .isPresent());
                yield new WriteStopped(
                        attempt.original(),
                        new BatchWriteResult(new BatchSubmission.NotStarted(), new HandoffEvidence.Unproven()));
            }
            default -> resolved(attempt, event);
        };
    }

    private static BatchPhase resolved(BatchAttempt attempt, Event event) {
        return switch (event) {
            case VerifiedUpload verified -> {
                check(verified.file.upload().equals(attempt.original())
                        && verified.file.submissionProof().exchange().equals(attempt.exchange()));
                yield new VerifiedFile(verified.file);
            }
            case RecordedAcceptance recorded -> {
                check(recorded.batch.creation().equals(attempt.original())
                        && recorded.batch.manifest().id().equals(attempt.batch()));
                yield new Accepted(recorded.batch);
            }
            default -> throw invalid();
        };
    }

    private static boolean bound(HandoffEvidence handoff, BatchAttempt attempt) {
        return !(handoff instanceof HandoffEvidence.Proven proven)
                || proven.exchange().equals(attempt.exchange());
    }

    private static void check(boolean valid) {
        if (!valid) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return DEFAULT.refused(
                RefusalRule.BINDING, "batch phase", new IllegalArgumentException("Invalid batch phase transition"));
    }

    record ManifestPending(BatchPreparation request) implements BatchPhase {}

    record PreparationRefused(BatchPreparing.Refused refusal) implements BatchPhase {}

    record UploadReady(FrozenBatchStage.Upload stage) implements BatchPhase {}

    record CreationReady(FrozenBatchStage.FileCreation stage) implements BatchPhase {}

    record UploadSubmitted(BatchAttempt attempt) implements BatchPhase {}

    record CreationSubmitted(BatchAttempt attempt) implements BatchPhase {}

    record VerifiedFile(UploadedFile file) implements BatchPhase {}

    sealed interface Unresolved extends BatchPhase {
        BatchWriteResult result();
    }

    record UploadUnresolved(BatchAttempt attempt, BatchWriteResult result) implements Unresolved {}

    record CreationUnresolved(BatchAttempt attempt, BatchWriteResult result) implements Unresolved {}

    record WriteStopped(OriginalBatchStage original, BatchWriteResult result) implements BatchPhase {}

    record ConfirmedNonexecution(BatchAttempt attempt, BatchSubmission.TurnedAway outcome, HandoffEvidence handoff)
            implements BatchPhase {}

    record Accepted(AcceptedBatch batch) implements BatchPhase {}

    record Observed(AcceptedBatch batch, BatchStatus status) implements BatchPhase {}

    record ReadComplete(BatchRetrieval result) implements BatchPhase {}

    record Reading(BatchRead request) implements BatchPhase {}

    sealed interface Event {}

    record PreparedUpload(FrozenBatchStage.Upload stage) implements Event {}

    record PreparationFailed(BatchPreparing.Refused refusal) implements Event {}

    record PreparedCreation(FrozenBatchStage.FileCreation stage) implements Event {}

    record CreationPreparationFailed(BatchPreparing.Refused refusal) implements Event {}

    record Sent(BatchAttempt attempt) implements Event {}

    record Stopped(BatchWriteResult result) implements Event {}

    record TemporarilyRefused(BatchSubmission.TurnedAway outcome, HandoffEvidence handoff) implements Event {}

    record VerifiedUpload(UploadedFile file) implements Event {}

    record RecordedAcceptance(AcceptedBatch batch) implements Event {}

    record LookupUnresolved(BatchLookup result) implements Event {}

    record ProvedNonhandoff(BatchAttemptAuthority.Reading.NotHandedOff proof) implements Event {}

    record StatusObserved(BatchStatus status) implements Event {}

    record ReadStarted(BatchRead request) implements Event {}

    record ReadFinished(BatchRetrieval result) implements Event {}
}
