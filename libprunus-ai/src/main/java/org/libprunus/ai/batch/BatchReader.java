package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.security.MessageDigest;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.bytes.Bytes;

final class BatchReader {

    private final BatchAssembly assembly;

    BatchReader(BatchAssembly assembly) {
        this.assembly = assembly;
    }

    BatchRetrieval retrieve(BatchRead request, BatchOptions options) {
        require(request, "batch read", DEFAULT);
        require(options, "batch options", DEFAULT);
        var original = request.batch().creation();
        var profile = assembly.profile(original);
        if (profile.isEmpty() || assembly.expired(options, Optional.of(request.resultDeadline()))) {
            return new BatchRetrieval.Unavailable();
        }
        try {
            var registered = profile.orElseThrow();
            var exact = request.object().exact(assembly.bounds());
            var send = assembly.original(
                            original,
                            AdmissionOperation.RETRIEVAL,
                            registered.codec().encodeRead(exact, Optional.empty()),
                            options)
                    .builder()
                    .notAfter(request.resultDeadline())
                    .preExecute(() -> switch (assembly.reads().start(request)) {
                        case STARTED -> TransportSubmission.PreExecuteDecision.ALLOW;
                        case CLOSED -> TransportSubmission.PreExecuteDecision.CLOSED;
                        case INDETERMINATE -> TransportSubmission.PreExecuteDecision.UNAVAILABLE;
                        case null -> TransportSubmission.PreExecuteDecision.UNAVAILABLE;
                    });
            var receiver = new Records(request, exact, registered.codec(), assembly.clock());
            var limits = limited(
                    registered.constraints().transport().reception(),
                    request.reserved().limit());
            var received = assembly.execute(
                    send.build(), new BatchAssembly.ExchangeInput(limits, ReceiveBoundary.Format.JSONL, receiver));
            return switch (received) {
                case TransportExchange.Redirected redirected -> new BatchRetrieval.Redirected(redirected.redirect());
                case TransportExchange.NotStarted ignored -> new BatchRetrieval.Unavailable();
                case TransportExchange.StoppedBeforeHandoff ignored -> new BatchRetrieval.Unavailable();
                case TransportExchange.Result result when !result.executeEntered() -> new BatchRetrieval.Unavailable();
                case TransportExchange.Result result -> {
                    var reading = BatchPhase.advance(
                            new BatchPhase.Accepted(request.batch()), new BatchPhase.ReadStarted(request));
                    yield ((BatchPhase.ReadComplete)
                                    BatchPhase.advance(reading, new BatchPhase.ReadFinished(receiver.finish(result))))
                            .result();
                }
            };
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch retrieval");
            return new BatchRetrieval.Unavailable();
        }
    }

    private static ReceptionLimits limited(ReceptionLimits registered, RetrievalLimit reserved) {
        return ReceptionLimits.builder()
                .wireBytes(Math.min(registered.wireBytes(), reserved.bytes()))
                .decodedBytes(Math.min(registered.decodedBytes(), reserved.bytes()))
                .records(Math.min(registered.records(), reserved.records()))
                .headerCount(registered.headerCount())
                .headerBytes(registered.headerBytes())
                .recordBytes(registered.recordBytes())
                .jsonDepth(registered.jsonDepth())
                .observationBytes(registered.observationBytes())
                .bodyIdle(registered.bodyIdle())
                .build();
    }

    private static final class Records implements BatchAssembly.Receiver {

        private final BatchRead request;
        private final BatchProtocol.ExactObject exact;
        private final BatchProtocol codec;
        private final Clock clock;
        private final MessageDigest prefix = BatchFileBody.newDigest();
        private final TreeMap<Integer, BatchMemberResult> members = new TreeMap<>();
        private final LinkedHashSet<CustomId> conflicts = new LinkedHashSet<>();
        private List<BatchMemberResult> late = List.of();
        private Reception reception = Inactive.AWAITING_HEADERS;
        private long records;
        private long progress;

        private sealed interface Reception {}

        private enum Inactive implements Reception {
            AWAITING_HEADERS,
            INTERRUPTED
        }

        private record CheckingPrefix(BatchProtocol.ResultDecoder decoder) implements Reception {}

        private record Decoding(BatchProtocol.ResultDecoder decoder) implements Reception {}

        private Records(BatchRead request, BatchProtocol.ExactObject exact, BatchProtocol codec, Clock clock) {
            this.request = request;
            this.exact = exact;
            this.codec = codec;
            this.clock = clock;
            progress = request.checkpoint().recordsRead();
        }

        @Override
        public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead head) {
            if (reception != Inactive.AWAITING_HEADERS || head.status() < 200 || head.status() >= 300) {
                return stop(RefusalRule.CONSTRAINT, "batch result headers");
            }
            var opened = codec.openResults(
                    head,
                    exact,
                    id -> request.batch().manifest().memberFacts(id).map(BatchManifest.MemberFacts::decoding));
            if (opened.verifiedObject().filter(exact::equals).isEmpty()) {
                return stop(RefusalRule.BINDING, "batch result object");
            }
            if (progress == 0
                    && !ReadCheckpoint.EMPTY_PREFIX.equals(request.checkpoint().verifiedPrefix())) {
                return stop(RefusalRule.BINDING, "batch result prefix");
            }
            reception = progress == 0 ? new Decoding(opened) : new CheckingPrefix(opened);
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }

        @Override
        public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
            try {
                return switch (reception) {
                    case Inactive ignored -> stop(RefusalRule.CONSTRAINT, "batch result stream");
                    case CheckingPrefix checking -> {
                        append(record.data());
                        if (++records == progress) {
                            if (!digest().equals(request.checkpoint().verifiedPrefix())) {
                                yield stop(RefusalRule.BINDING, "batch result prefix");
                            }
                            reception = new Decoding(checking.decoder());
                        }
                        yield ReceiveBoundary.RecordDisposition.ACCEPT;
                    }
                    case Decoding decoding -> decode(decoding.decoder(), record.data());
                };
            } catch (RuntimeException failure) {
                return stop(RefusalRule.FAILED, "batch result record");
            }
        }

        private ReceiveBoundary.RecordDisposition decode(BatchProtocol.ResultDecoder decoder, Bytes row) {
            var decoded = decoder.decode(row);
            var member = decoded.flatMap(value -> request.batch().manifest().member(value.id()));
            if (!clock.instant().isBefore(request.resultDeadline())) {
                if (member.isPresent()) {
                    var value = decoded.orElseThrow();
                    late = List.of(new BatchMemberResult(value.id(), value.outcome()));
                }
                return stop(RefusalRule.WINDOW, "batch result deadline");
            }
            if (member.isPresent()) {
                var position = member.orElseThrow();
                if (!conflicts.contains(position.id())) {
                    var result = new BatchMemberResult(
                            position.id(), decoded.orElseThrow().outcome());
                    var previous = members.putIfAbsent(position.ordinal(), result);
                    if (previous != null && !previous.equals(result)) {
                        members.remove(position.ordinal());
                        conflicts.add(position.id());
                    }
                }
            }
            append(row);
            progress = ++records;
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }

        private ReceiveBoundary.RecordDisposition stop(RefusalRule rule, String subject) {
            DEFAULT.logRefusal(rule, subject);
            reception = Inactive.INTERRUPTED;
            return ReceiveBoundary.RecordDisposition.STOP;
        }

        private void append(Bytes row) {
            prefix.update(row.asReadOnlyBuffer());
            prefix.update((byte) '\n');
        }

        private Bytes digest() {
            try {
                return Bytes.copyOf(((MessageDigest) prefix.clone()).digest());
            } catch (CloneNotSupportedException failure) {
                throw new IllegalStateException("SHA-256 checkpoint is unavailable", failure);
            }
        }

        @Override
        public void cleanupFailed() {
            reception = Inactive.INTERRUPTED;
        }

        private BatchRetrieval finish(TransportExchange.Result result) {
            var used = new RetrievalUsage(result.wireBytesAdmitted(), result.recordsAdmitted());
            var checkpoint = request.checkpoint();
            if (progress > checkpoint.recordsRead()) {
                checkpoint = new ReadCheckpoint(request.object(), progress, digest());
            }
            var page = new RetrievalPage(List.copyOf(members.values()), checkpoint, used, List.copyOf(conflicts), late);
            if (reception instanceof Inactive) {
                return new BatchRetrieval.Interrupted(page, result.evidence());
            }
            return switch (result.receiveStop().orElse(null)) {
                case VERIFIED_EOF ->
                    reception instanceof Decoding && result instanceof TransportExchange.Received
                            ? new BatchRetrieval.Ended(page)
                            : new BatchRetrieval.Interrupted(page, result.evidence());
                case BUDGET_STOP -> new BatchRetrieval.BudgetExhausted(page);
                case null -> new BatchRetrieval.Interrupted(page, result.evidence());
            };
        }
    }
}
