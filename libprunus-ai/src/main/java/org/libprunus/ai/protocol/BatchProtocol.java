package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.BatchStageId;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedRequest;
import org.libprunus.ai.protocol.TransportExchange.ResponseHead;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
public interface BatchProtocol {

    int maximumLookupPages();

    BlockEncoding encodeMember(CustomId id, ProjectedRequest request, int maximumBytes);

    UploadFraming uploadFraming(String boundary);

    FrozenRequest encodeCreation(RemoteFileId file);

    FrozenRequest encodeLookup(LookupRequest request);

    FrozenRequest encodeStatus(RemoteBatchId batch);

    FrozenRequest encodeRead(ExactObject object, Optional<Bytes> cursor);

    WriteResponse classifyWrite(OriginalWrite original, ResponseHead head, Bytes body);

    LookupPage decodeLookup(ResponseHead head, Bytes body);

    StatusResponse decodeStatus(ResponseHead head, Bytes body);

    ResultDecoder openResults(
            ResponseHead head, ExactObject original, Function<CustomId, Optional<MemberDecoding>> members);

    @NotApi
    interface Disposal extends BatchProtocol {

        FrozenRequest encodeCleanup(ExactObject object);

        Optional<ExactObject> verifiedAbsent(ResponseHead head, Bytes evidence);
    }

    @NotApi
    record UploadFraming(FrozenRequest target, Bytes partHeaders, Optional<Bytes> trailingPayload) {
        public UploadFraming {
            require(target, "upload target", DEFAULT);
            require(partHeaders, "upload part headers", DEFAULT);
            require(trailingPayload, "upload trailing payload", DEFAULT);
            DEFAULT.requireCondition(
                    target.body().size() == 0,
                    "upload target",
                    RefusalRule.CONSTRAINT,
                    "Multipart upload target must have an empty body");
        }
    }

    @NotApi
    record MemberDecoding(AnswerFormat format, int maximumOutputTokens) {
        public MemberDecoding {
            require(format, "member answer format", DEFAULT);
            DEFAULT.requirePositive(maximumOutputTokens, "maximum output tokens");
        }
    }

    @NotApi
    record LookupRequest(
            BatchStageId stage, Optional<ExchangeId> original, AdmissionOperation write, Optional<Bytes> cursor) {
        public LookupRequest {
            require(stage, "batch stage id", DEFAULT);
            require(original, "original exchange", DEFAULT);
            require(write, "batch write operation", DEFAULT);
            require(cursor, "lookup continuation", DEFAULT);
            DEFAULT.requireCondition(
                    ProtocolPlan.BATCH_CREATION_OPERATIONS.contains(write),
                    "batch write operation",
                    RefusalRule.OPERATION,
                    "Batch lookup requires a file write operation");
        }
    }

    @NotApi
    sealed interface OriginalWrite {

        SubmissionIdentity identity();

        @NotApi
        record Upload(SubmissionIdentity identity, Bytes fileDigest) implements OriginalWrite {
            public Upload {
                require(identity, "original upload", DEFAULT);
                DEFAULT.requireSha256(require(fileDigest, "file digest", DEFAULT), "file digest");
            }
        }

        @NotApi
        record Creation(SubmissionIdentity identity, RemoteFileId input) implements OriginalWrite {
            public Creation {
                require(identity, "original creation", DEFAULT);
                require(input, "original input file", DEFAULT);
            }
        }
    }

    @NotApi
    sealed interface WriteResponse {

        @NotApi
        record Accepted(SubmissionMatch match) implements WriteResponse {
            public Accepted {
                require(match, "submission match", DEFAULT);
            }
        }

        @NotApi
        record Refused(CallOutcome.Refused outcome) implements WriteResponse {
            public Refused {
                require(outcome, "refused batch outcome", DEFAULT);
            }
        }

        @NotApi
        record TurnedAway(CallOutcome.TurnedAway outcome) implements WriteResponse {
            public TurnedAway {
                require(outcome, "turned-away batch outcome", DEFAULT);
            }
        }

        @NotApi
        record Uncertain(TransportEvidence evidence) implements WriteResponse {
            public Uncertain {
                require(evidence, "transport evidence", DEFAULT);
            }
        }
    }

    @NotApi
    record SubmissionMatch(SubmissionIdentity original, AcceptedObject object) {
        public SubmissionMatch {
            require(original, "original submission", DEFAULT);
            require(object, "accepted object", DEFAULT);
        }
    }

    @NotApi
    record SubmissionIdentity(BatchStageId stage, ExchangeId exchange, Origin origin, Bytes manifestDigest) {
        public SubmissionIdentity {
            require(stage, "batch stage id", DEFAULT);
            require(exchange, "exchange id", DEFAULT);
            require(origin, "original batch origin", DEFAULT);
            DEFAULT.requireSha256(require(manifestDigest, "manifest digest", DEFAULT), "manifest digest");
        }
    }

    @NotApi
    record Origin(DestinationBinding destination, OperationRoute route) {
        public Origin {
            require(destination, "destination", DEFAULT);
            require(route, "operation route", DEFAULT);
        }
    }

    @NotApi
    sealed interface AcceptedObject {

        @NotApi
        record File(RemoteFileId id, Bytes fileDigest, ExactObject cleanupTarget, Bytes evidence)
                implements AcceptedObject {
            public File {
                require(id, "remote file id", DEFAULT);
                DEFAULT.requireSha256(require(fileDigest, "file digest", DEFAULT), "file digest");
                require(cleanupTarget, "cleanup target", DEFAULT);
                require(evidence, "upload submission evidence", DEFAULT);
            }
        }

        @NotApi
        record Container(RemoteBatchId id, RemoteFileId input) implements AcceptedObject {
            public Container {
                require(id, "remote batch id", DEFAULT);
                require(input, "original file id", DEFAULT);
            }
        }
    }

    @NotApi
    final class LookupPage {

        private final List<SubmissionMatch> matches;
        private final Optional<Bytes> next;

        public LookupPage(List<SubmissionMatch> matches, Optional<Bytes> next, ConstructionBounds bounds) {
            String subject = "lookup matches";
            List<SubmissionMatch> supplied = require(matches, subject, DEFAULT, PLURAL);
            requireItemCount(supplied.size(), subject, requireBounds(bounds).items(), ITEM_COUNT);
            this.matches = DEFAULT.copyOf(supplied, subject);
            this.next = require(next, "lookup continuation", DEFAULT);
        }

        public List<SubmissionMatch> matches() {
            return matches;
        }

        public Optional<Bytes> next() {
            return next;
        }
    }

    @NotApi
    sealed interface StatusResponse {

        @NotApi
        sealed interface Bound extends StatusResponse {
            RemoteBatchId batch();

            RemoteFileId input();
        }

        @NotApi
        record Pending(RemoteBatchId batch, RemoteFileId input) implements Bound {
            public Pending {
                require(batch, "remote batch id", DEFAULT);
                require(input, "original file id", DEFAULT);
            }
        }

        @NotApi
        record Ready(RemoteBatchId batch, RemoteFileId input, Optional<ExactObject> result, Optional<ExactObject> error)
                implements Bound {
            public Ready {
                require(batch, "remote batch id", DEFAULT);
                require(input, "original file id", DEFAULT);
                require(result, "result object", DEFAULT);
                require(error, "error object", DEFAULT);
                DEFAULT.requireCondition(
                        result.isPresent() || error.isPresent(),
                        "batch result objects",
                        RefusalRule.CONSTRAINT,
                        "Ready requires a result or error object");
            }
        }

        @NotApi
        record VerifiedEmpty(RemoteBatchId batch, RemoteFileId input) implements Bound {
            public VerifiedEmpty {
                require(batch, "remote batch id", DEFAULT);
                require(input, "original file id", DEFAULT);
            }
        }

        @NotApi
        record Failed(RemoteBatchId batch, RemoteFileId input, TransportEvidence evidence) implements Bound {
            public Failed {
                require(batch, "remote batch id", DEFAULT);
                require(input, "original file id", DEFAULT);
                require(evidence, "transport evidence", DEFAULT);
            }
        }

        @NotApi
        record Unavailable() implements StatusResponse {}
    }

    @NotApi
    record ExactObject(RemoteFileId id, Locator locator) {
        public ExactObject {
            require(id, "remote file id", DEFAULT);
            require(locator, "object locator", DEFAULT);
        }
    }

    @NotApi
    sealed interface Locator {

        @NotApi
        final class Versioned implements Locator {

            private final String version;

            public Versioned(String version, ConstructionBounds bounds) {
                requireBounds(bounds).requireIdentifierText(version, "object version");
                this.version = version;
            }

            public String version() {
                return version;
            }

            @Override
            public boolean equals(@Nullable Object other) {
                return other instanceof Versioned value && version.equals(value.version);
            }

            @Override
            public int hashCode() {
                return version.hashCode();
            }
        }

        @NotApi
        record Immutable() implements Locator {}
    }

    @NotApi
    interface ResultDecoder {

        Optional<ExactObject> verifiedObject();

        Optional<MemberResult> decode(Bytes record);

        Optional<Bytes> continuation();
    }

    @NotApi
    record MemberResult(CustomId id, CallOutcome outcome) {
        public MemberResult {
            require(id, "custom id", DEFAULT);
            require(outcome, "member outcome", DEFAULT);
        }
    }
}
