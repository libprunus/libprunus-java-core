package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.outcome.HandoffBasis;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.bytes.Bytes;

final class BatchExchange {

    private static final HandoffEvidence.Unproven UNPROVEN = new HandoffEvidence.Unproven();
    private static final Bytes EMPTY = Bytes.copyOf(new byte[0]);
    private final BatchAssembly assembly;

    BatchExchange(BatchAssembly assembly) {
        this.assembly = assembly;
    }

    BatchWriteResult write(WriteStage write) {
        var stage = write.stage;
        var options = write.options;
        var fields = BatchStageFields.of(stage);
        var original = fields.original();
        var profile = assembly.profile(original);
        if (profile.isEmpty()) {
            return stopped(HandoffStopReason.ADMISSION);
        }
        if (options.cancellation().cancelled()) {
            return stopped(HandoffStopReason.CANCELLED);
        }
        if (assembly.expired(options, fields.notAfter())) {
            return new BatchWriteResult(new BatchSubmission.NotStarted(), UNPROVEN);
        }
        var opened = profile.orElseThrow();
        var operation = writeOperation(original);
        var request = assembly.original(original, operation, fields.request(), options);
        Optional<UploadedFile> upload = stage instanceof FrozenBatchStage.FileCreation creation
                ? Optional.of(creation.file())
                : Optional.empty();
        var attempt = new BatchAttempt(
                original,
                request.identity(),
                fields.requestDigest(),
                fields.manifest().id(),
                upload);
        var send = request.builder().retryAfterInspection(TransportSubmission.RetryAfterInspection.INSPECT);
        fields.notAfter().ifPresent(send::notAfter);
        send.preExecute(() -> switch (assembly.attempts().consume(attempt)) {
            case CONSUMED -> TransportSubmission.PreExecuteDecision.ALLOW;
            case CLOSED -> TransportSubmission.PreExecuteDecision.CLOSED;
            case UNAVAILABLE -> TransportSubmission.PreExecuteDecision.UNAVAILABLE;
            case null -> TransportSubmission.PreExecuteDecision.UNAVAILABLE;
        });
        var receiver = new ControlResponse();
        var result = assembly.execute(
                send.build(),
                new BatchAssembly.ExchangeInput(
                        opened.constraints().transport().reception(), ReceiveBoundary.Format.JSON, receiver));
        BatchWriteResult observation = switch (result) {
            case TransportExchange.NotStarted stop ->
                switch (stop.reason()) {
                    case START_WINDOW_CLOSED, TOTAL_WINDOW_CLOSED ->
                        new BatchWriteResult(new BatchSubmission.NotStarted(), UNPROVEN);
                    case ATTEMPT_CLOSED -> stopped(HandoffStopReason.BATCH_ATTEMPT_CONSUMPTION_CLOSED);
                    case ATTEMPT_UNAVAILABLE -> stopped(HandoffStopReason.BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE);
                };
            case TransportExchange.StoppedBeforeHandoff stop -> stopped(stop.reason());
            case TransportExchange.Redirected redirected ->
                new BatchWriteResult(new BatchSubmission.Redirected(redirected.redirect()), redirected.handoff());
            case TransportExchange.Uncertain uncertain -> uncertain(uncertain.evidence(), uncertain.handoff());
            case TransportExchange.Received received
            when receiver.received(received) -> finishWrite(opened, attempt, receiver, received);
            case TransportExchange.Received received -> uncertain(received.evidence(), received.handoff());
        };
        return BatchPhase.completed(stage, attempt, observation);
    }

    BatchLookup lookup(OriginalBatchStage stage, BatchOptions options) {
        require(stage, "original batch stage", DEFAULT);
        require(options, "batch options", DEFAULT);
        var profile = assembly.profile(stage);
        if (profile.isEmpty() || options.cancellation().cancelled() || assembly.expired(options, Optional.empty())) {
            return new BatchLookup.Uncertain();
        }
        BatchAttemptAuthority.Reading reading;
        try {
            reading = assembly.attempts().read(stage);
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch lookup");
            return new BatchLookup.Uncertain();
        }
        return switch (reading) {
            case BatchAttemptAuthority.Reading.NotHandedOff proof ->
                proof.attempt().filter(attempt -> !attempt.matches(stage)).isPresent()
                        ? new BatchLookup.Uncertain()
                        : new BatchLookup.NotHandedOff();
            case BatchAttemptAuthority.Reading.Sent sent ->
                sent.attempt().matches(stage)
                        ? lookupPages(stage, options, profile.orElseThrow(), sent.attempt())
                        : new BatchLookup.Uncertain();
            case BatchAttemptAuthority.Reading.Unavailable ignored -> new BatchLookup.Uncertain();
            case null -> new BatchLookup.Uncertain();
        };
    }

    BatchStatus status(AcceptedBatch batch, BatchOptions options) {
        require(batch, "accepted batch", DEFAULT);
        require(options, "batch options", DEFAULT);
        var profile = assembly.profile(batch.creation());
        if (profile.isEmpty()) {
            return new BatchStatus.Unavailable();
        }
        var original = batch.creation();
        try {
            var opened = profile.orElseThrow();
            var receiver = new ControlResponse();
            var request = assembly.original(
                    original, AdmissionOperation.STATUS, opened.codec().encodeStatus(batch.id()), options);
            var outcome = assembly.execute(
                    request.builder().build(),
                    new BatchAssembly.ExchangeInput(
                            opened.constraints().transport().reception(), ReceiveBoundary.Format.JSON, receiver));
            if (outcome instanceof TransportExchange.Redirected redirected) {
                return new BatchStatus.Redirected(redirected.redirect());
            }
            if (!receiver.received(outcome)) {
                return new BatchStatus.Unavailable();
            }
            var response = opened.codec().decodeStatus(receiver.headers(), receiver.body);
            if (!(response instanceof BatchProtocol.StatusResponse.Bound bound)
                    || !batch.id().equals(bound.batch())
                    || !(original.lookupFacts().orElse(null) instanceof OriginalBatchStage.CreationFacts creation)
                    || !creation.upload().file().equals(bound.input())) {
                return new BatchStatus.Unavailable();
            }
            BatchStatus status = switch (bound) {
                case BatchProtocol.StatusResponse.Pending ignored -> new BatchStatus.Pending();
                case BatchProtocol.StatusResponse.Failed failed -> new BatchStatus.Failed(failed.evidence());
                case BatchProtocol.StatusResponse.VerifiedEmpty ignored -> new BatchStatus.Ready(java.util.List.of());
                case BatchProtocol.StatusResponse.Ready ready -> {
                    var objects = new ArrayList<BatchObject>();
                    ready.result().ifPresent(value -> objects.add(object(original, BatchObjectKind.RESULT, value)));
                    ready.error().ifPresent(value -> objects.add(object(original, BatchObjectKind.ERROR, value)));
                    yield new BatchStatus.Ready(objects);
                }
            };
            return ((BatchPhase.Observed)
                            BatchPhase.advance(new BatchPhase.Accepted(batch), new BatchPhase.StatusObserved(status)))
                    .status();
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch status");
            return new BatchStatus.Unavailable();
        }
    }

    private BatchLookup lookupPages(
            OriginalBatchStage original, BatchOptions options, BatchAssembly.Profile profile, BatchAttempt attempt) {
        Optional<Bytes> cursor = Optional.empty();
        BatchProtocol.@Nullable SubmissionMatch match = null;
        try {
            int maximum = profile.codec().maximumLookupPages();
            for (int page = 0; page < maximum; page++) {
                if (options.cancellation().cancelled() || assembly.expired(options, Optional.empty())) {
                    break;
                }
                var lookup = new BatchProtocol.LookupRequest(
                        original.stage(), Optional.of(attempt.exchange()), writeOperation(original), cursor);
                var request = assembly.original(
                        original, AdmissionOperation.LOOKUP, profile.codec().encodeLookup(lookup), options);
                var receiver = new ControlResponse();
                var response = assembly.execute(
                        request.builder().build(),
                        new BatchAssembly.ExchangeInput(
                                profile.constraints().transport().reception(), ReceiveBoundary.Format.JSON, receiver));
                if (response instanceof TransportExchange.Redirected redirected) {
                    return new BatchLookup.Redirected(redirected.redirect());
                }
                if (!receiver.received(response)) {
                    break;
                }
                var found = profile.codec().decodeLookup(receiver.headers(), receiver.body);
                for (BatchProtocol.SubmissionMatch candidate : found.matches()) {
                    if (matches(attempt, original, candidate)) {
                        if (match != null) {
                            return new BatchLookup.Uncertain();
                        }
                        match = candidate;
                    }
                }
                if (found.next().isEmpty()) {
                    if (options.cancellation().cancelled()
                            || !options.window().remaining().total().isPositive()) {
                        return new BatchLookup.Uncertain();
                    }
                    if (match == null) {
                        return new BatchLookup.Uncertain();
                    }
                    return accepted(profile, attempt, original, match)
                            .<BatchLookup>map(object ->
                                    new BatchLookup.Found(BatchPhase.accepted(BatchPhase.sent(attempt), object)
                                            .object()))
                            .orElseGet(BatchLookup.Uncertain::new);
                }
                if (found.next().equals(cursor)) {
                    break;
                }
                cursor = found.next();
            }
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch lookup");
            return new BatchLookup.Uncertain();
        }
        return new BatchLookup.Uncertain();
    }

    private BatchWriteResult finishWrite(
            BatchAssembly.Profile profile,
            BatchAttempt attempt,
            ControlResponse receiver,
            TransportExchange.Received result) {
        try {
            var classified = profile.codec().classifyWrite(originalWrite(attempt), receiver.headers(), receiver.body);
            HandoffEvidence proof = result.handoff() instanceof HandoffEvidence.Proven
                    ? result.handoff()
                    : new HandoffEvidence.Proven(
                            attempt.exchange(),
                            HandoffBasis.TRUSTED_RESPONSE,
                            receiver.headers().observedAt());
            var head = receiver.headers();
            return switch (classified) {
                case BatchProtocol.WriteResponse.Accepted verified
                when head.status() >= 200
                        && head.status() < 300
                        && matches(attempt, attempt.original(), verified.match()) ->
                    accepted(profile, attempt, attempt.original(), verified.match())
                            .map(value -> new BatchWriteResult(new BatchSubmission.Accepted(value), proof))
                            .orElseGet(() -> uncertain(result.evidence(), proof));
                case BatchProtocol.WriteResponse.Refused refused
                when matchesStatus(refused.outcome().evidence().transport(), head) ->
                    new BatchWriteResult(new BatchSubmission.Refused(refused.outcome()), proof);
                case BatchProtocol.WriteResponse.TurnedAway refused
                when matchesStatus(refused.outcome().evidence().transport(), head)
                        && head.retryAfter()
                                .filter(refused.outcome().delay()::equals)
                                .isPresent() ->
                    new BatchWriteResult(new BatchSubmission.TurnedAway(refused.outcome()), proof);
                case BatchProtocol.WriteResponse.Uncertain unknown -> uncertain(unknown.evidence(), result.handoff());
                case BatchProtocol.WriteResponse.Accepted ignored -> uncertain(result.evidence(), result.handoff());
                case BatchProtocol.WriteResponse.Refused ignored -> uncertain(result.evidence(), result.handoff());
                case BatchProtocol.WriteResponse.TurnedAway ignored -> uncertain(result.evidence(), result.handoff());
            };
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch write response");
            return uncertain(result.evidence(), result.handoff());
        }
    }

    private static boolean matchesStatus(TransportEvidence evidence, TransportExchange.ResponseHead head) {
        return evidence.problems().isEmpty() && evidence.status().orElse(0) == head.status();
    }

    private static BatchProtocol.OriginalWrite originalWrite(BatchAttempt attempt) {
        var stage = attempt.original();
        var identity = new BatchProtocol.SubmissionIdentity(
                stage.stage(),
                attempt.exchange(),
                new BatchProtocol.Origin(stage.destination(), stage.route()),
                stage.manifestDigest());
        return switch (stage.lookupFacts().orElseThrow()) {
            case OriginalBatchStage.UploadFacts upload ->
                new BatchProtocol.OriginalWrite.Upload(identity, upload.fileDigest());
            case OriginalBatchStage.CreationFacts creation ->
                new BatchProtocol.OriginalWrite.Creation(
                        identity, creation.upload().file());
        };
    }

    private static boolean matches(
            BatchAttempt attempt, OriginalBatchStage expected, BatchProtocol.SubmissionMatch candidate) {
        var identity = candidate.original();
        if (!identity.stage().equals(expected.stage())
                || !identity.exchange().equals(attempt.exchange())
                || !identity.origin().destination().equals(expected.destination())
                || !identity.origin().route().equals(expected.route())
                || !identity.manifestDigest().equals(expected.manifestDigest())) {
            return false;
        }
        return switch (candidate.object()) {
            case BatchProtocol.AcceptedObject.File file ->
                expected.kind() == BatchStageKind.UPLOAD
                        && file.id().equals(file.cleanupTarget().id())
                        && file.evidence().size() > 0
                        && expected.lookupFacts()
                                .or(attempt.original()::lookupFacts)
                                .filter(facts -> facts.fileDigest().equals(file.fileDigest()))
                                .isPresent();
            case BatchProtocol.AcceptedObject.Container container ->
                expected.kind() == BatchStageKind.FILE_CREATION
                        && attempt.originalUpload()
                                .filter(file -> file.id().equals(container.input()))
                                .isPresent();
        };
    }

    private Optional<BatchAcceptedObject> accepted(
            BatchAssembly.Profile profile,
            BatchAttempt attempt,
            OriginalBatchStage original,
            BatchProtocol.SubmissionMatch match) {
        return switch (match.object()) {
            case BatchProtocol.AcceptedObject.File file ->
                original.lookupFacts()
                        .or(attempt.original()::lookupFacts)
                        .map(facts -> new BatchAcceptedObject.File(new UploadedFile(
                                file.id(),
                                original,
                                facts.fileDigest(),
                                object(original, BatchObjectKind.INPUT, file.cleanupTarget()),
                                new UploadSubmissionProof(original, attempt.exchange(), file.evidence()),
                                facts.manifest(),
                                facts.manifest().earliestMemberStart())));
            case BatchProtocol.AcceptedObject.Container container -> {
                var window = profile.constraints().batch().orElseThrow().resultWindow();
                var acceptance = new BatchAcceptance(original, container.id(), window);
                BatchAcceptanceReading reading;
                try {
                    reading = assembly.reads().recordAccepted(acceptance);
                } catch (RuntimeException failure) {
                    DEFAULT.logRefusal(RefusalRule.AUTHORITY_FAILURE, "batch acceptance");
                    yield Optional.empty();
                }
                if (!(reading instanceof BatchAcceptanceReading.Recorded recorded)
                        || !acceptance.matches(recorded.timing())) {
                    yield Optional.empty();
                }
                yield attempt.originalUpload()
                        .map(file -> new BatchAcceptedObject.Container(
                                new AcceptedBatch(container.id(), original, file.manifest(), recorded.timing())));
            }
        };
    }

    private BatchObject object(OriginalBatchStage original, BatchObjectKind kind, BatchProtocol.ExactObject exact) {
        var locator = switch (exact.locator()) {
            case BatchProtocol.Locator.Versioned version ->
                new ObjectLocator.Versioned(new ObjectVersion(version.version(), assembly.bounds()));
            case BatchProtocol.Locator.Immutable ignored -> new ObjectLocator.Immutable();
        };
        return new BatchObject(original, kind, exact.id().text(), locator, assembly.bounds());
    }

    private static AdmissionOperation writeOperation(OriginalBatchStage stage) {
        return switch (stage.kind()) {
            case UPLOAD -> AdmissionOperation.UPLOAD;
            case FILE_CREATION -> AdmissionOperation.FILE_CREATION;
        };
    }

    private static BatchWriteResult stopped(HandoffStopReason reason) {
        return new BatchWriteResult(new BatchSubmission.StoppedBeforeHandoff(reason), UNPROVEN);
    }

    private static BatchWriteResult uncertain(TransportEvidence evidence, HandoffEvidence handoff) {
        return new BatchWriteResult(new BatchSubmission.Uncertain(evidence), handoff);
    }

    private static final class ControlResponse implements BatchAssembly.Receiver {
        private enum Stage {
            AWAITING_HEAD,
            AWAITING_BODY,
            COMPLETE,
            INVALID
        }

        private Stage stage = Stage.AWAITING_HEAD;
        TransportExchange.@Nullable ResponseHead head;
        Bytes body = EMPTY;

        boolean received(TransportExchange.Result result) {
            return stage == Stage.COMPLETE
                    && head != null
                    && result instanceof TransportExchange.Received
                    && result.executeEntered()
                    && result.receiveStop().orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF
                    && result.recordsAdmitted() == 1
                    && result.decodedBytesAdmitted() == body.size()
                    && matchesStatus(result.evidence(), head);
        }

        TransportExchange.ResponseHead headers() {
            return require(head, "batch response headers", DEFAULT);
        }

        @Override
        public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead value) {
            if (stage != Stage.AWAITING_HEAD) {
                return invalidate();
            }
            head = value;
            stage = Stage.AWAITING_BODY;
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }

        @Override
        public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
            if (stage != Stage.AWAITING_BODY || record.eventName().isPresent()) {
                return invalidate();
            }
            body = record.data();
            stage = Stage.COMPLETE;
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }

        private ReceiveBoundary.RecordDisposition invalidate() {
            stage = Stage.INVALID;
            head = null;
            body = EMPTY;
            return ReceiveBoundary.RecordDisposition.STOP;
        }
    }

    record WriteStage(FrozenBatchStage stage, BatchOptions options) {

        WriteStage {
            require(stage, "frozen batch stage", DEFAULT);
            require(options, "batch options", DEFAULT);
        }
    }
}
