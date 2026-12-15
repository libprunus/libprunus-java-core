package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.bytes.Bytes;

record BatchDisposal(BatchAssembly assembly) {

    BatchCleanup clean(BatchObject object, BatchOptions options) {
        require(object, "cleanup object", DEFAULT);
        require(options, "batch options", DEFAULT);
        var profile = assembly.profile(object.original());
        if (profile.isEmpty() || assembly.expired(options, Optional.empty())) {
            return BatchCleanup.State.UNAVAILABLE;
        }
        var registered = profile.orElseThrow();
        if (!(registered.codec() instanceof BatchProtocol.Disposal codec)) {
            return BatchCleanup.State.UNAVAILABLE;
        }
        try {
            var exact = object.exact(assembly.bounds());
            var request = codec.encodeCleanup(exact);
            if (request.method() != HttpMethod.DELETE) {
                return BatchCleanup.State.UNAVAILABLE;
            }
            var exchange = assembly.original(object.original(), AdmissionOperation.CLEANUP, request, options);
            var receiver = new Deletion();
            var original = exchange.builder()
                    .preExecute(() -> receiver.claim(assembly.attempts(), object, exchange.identity()))
                    .build();
            var result = assembly.execute(
                    original,
                    new BatchAssembly.ExchangeInput(
                            registered.constraints().transport().reception(), ReceiveBoundary.Format.JSON, receiver));
            if (result instanceof TransportExchange.Redirected redirect) {
                return new BatchCleanup.Redirected(redirect.redirect());
            }
            return receiver.settle(original, result, codec, exact);
        } catch (RuntimeException failure) {
            DEFAULT.logRefusal(RefusalRule.FAILED, "batch cleanup");
            return BatchCleanup.State.UNAVAILABLE;
        }
    }

    private static final class Deletion implements BatchAssembly.Receiver {

        private volatile BatchAttemptAuthority.@Nullable DeletionHandoff handoff;
        private TransportExchange.@Nullable ResponseHead headers;
        private @Nullable Bytes evidence;

        TransportSubmission.PreExecuteDecision claim(
                BatchAttemptAuthority authority, BatchObject object, ExchangeId exchange) {
            var issued = authority.consumeDeletion(object, exchange);
            if (issued.isEmpty()) {
                return TransportSubmission.PreExecuteDecision.CLOSED;
            }
            var committed = issued.orElseThrow();
            if (!object.equals(committed.object()) || !exchange.equals(committed.exchange())) {
                return TransportSubmission.PreExecuteDecision.UNAVAILABLE;
            }
            handoff = committed;
            return TransportSubmission.PreExecuteDecision.ALLOW;
        }

        @Override
        public ReceiveBoundary.RecordDisposition head(TransportExchange.ResponseHead value) {
            headers = value;
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }

        @Override
        public ReceiveBoundary.RecordDisposition record(ReceiveBoundary.ReceivedRecord record) {
            evidence = record.data();
            return ReceiveBoundary.RecordDisposition.ACCEPT;
        }

        BatchCleanup.State settle(
                TransportSubmission.OriginalAttempt original,
                TransportExchange.Result result,
                BatchProtocol.Disposal codec,
                BatchProtocol.ExactObject exact) {
            var committed = handoff;
            if (committed == null) {
                return BatchCleanup.State.UNAVAILABLE;
            }
            var head = headers;
            var body = evidence;
            if (!(result instanceof TransportExchange.Received received)
                    || !received.belongsTo(original)
                    || !received.executeEntered()
                    || !(received.handoff() instanceof HandoffEvidence.Proven)
                    || received.receiveStop().orElse(null) != TransportExchange.ReceiveStop.VERIFIED_EOF
                    || received.recordsAdmitted() != 1
                    || head == null
                    || body == null
                    || body.size() == 0) {
                return BatchCleanup.State.PENDING;
            }
            try {
                return codec.verifiedAbsent(head, body).filter(exact::equals).isPresent()
                                && committed.confirmAbsence(body)
                        ? BatchCleanup.State.VERIFIED
                        : BatchCleanup.State.PENDING;
            } catch (RuntimeException failure) {
                DEFAULT.logRefusal(RefusalRule.AUTHORITY_FAILURE, "batch cleanup proof");
                return BatchCleanup.State.PENDING;
            }
        }
    }
}
