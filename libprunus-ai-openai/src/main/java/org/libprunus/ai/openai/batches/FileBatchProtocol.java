package org.libprunus.ai.openai.batches;

import static org.libprunus.ai.construction.Validation.WIRE;

import java.util.Optional;
import java.util.function.Function;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.openai.responses.ResponsesMemberRequests;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedRequest;
import org.libprunus.ai.protocol.TransportExchange.ResponseHead;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
public final class FileBatchProtocol implements BatchProtocol.Disposal {

    private final FileBatchRequests requests;
    private final FileBatchReplies replies;
    private final ResponsesMemberRequests members;
    private final RouteConstraints route;

    public FileBatchProtocol(RouteConstraints route, ResponsesMemberRequests members) {
        this.route = route;
        this.members = members;
        requests = new FileBatchRequests(route, ConstructionBounds.PROFILE);
        replies = new FileBatchReplies(route.transport().reception());
    }

    @Override
    public int maximumLookupPages() {
        return 1;
    }

    @Override
    public BlockEncoding encodeMember(CustomId id, ProjectedRequest request, int maximumBytes) {
        if (!(request.original().input() instanceof Generation generation)) {
            return BlockEncoding.Problem.BINDING_MISMATCH;
        }
        FrozenRequest frozen;
        try {
            frozen = members.freeze(generation);
        } catch (IllegalArgumentException refused) {
            return BlockEncoding.Problem.INVALID;
        }
        return requests.encodeMember(id, frozen, maximumBytes);
    }

    @Override
    public UploadFraming uploadFraming(String boundary) {
        return requests.uploadFraming(boundary);
    }

    @Override
    public FrozenRequest encodeCreation(RemoteFileId file) {
        return requests.encodeCreation(file);
    }

    @Override
    public FrozenRequest encodeLookup(LookupRequest request) {
        throw unsupportedLookup();
    }

    @Override
    public FrozenRequest encodeStatus(RemoteBatchId batch) {
        return requests.encodeStatus(batch);
    }

    @Override
    public FrozenRequest encodeRead(ExactObject object, Optional<Bytes> cursor) {
        if (cursor.isPresent()) {
            throw WIRE.invalid(RefusalRule.CONSTRAINT, "result continuation", "Files content has no continuation");
        }
        return requests.encodeRead(object);
    }

    @Override
    public WriteResponse classifyWrite(OriginalWrite original, ResponseHead head, Bytes body) {
        return replies.classifyWrite(original, head, body);
    }

    @Override
    public LookupPage decodeLookup(ResponseHead head, Bytes body) {
        throw unsupportedLookup();
    }

    @Override
    public StatusResponse decodeStatus(ResponseHead head, Bytes body) {
        return replies.status(head, body);
    }

    @Override
    public ResultDecoder openResults(
            ResponseHead head, ExactObject original, Function<CustomId, Optional<MemberDecoding>> memberDecodings) {
        return new FileBatchResults(route.transport().reception(), members, head, original, memberDecodings);
    }

    @Override
    public FrozenRequest encodeCleanup(ExactObject object) {
        return requests.encodeCleanup(object);
    }

    @Override
    public Optional<ExactObject> verifiedAbsent(ResponseHead head, Bytes evidence) {
        return replies.deletedFile(head, evidence).map(id -> new ExactObject(id, new Locator.Immutable()));
    }

    private static UnsupportedOperationException unsupportedLookup() {
        return new UnsupportedOperationException("Files and batches carry no key that proves an original submission");
    }
}
