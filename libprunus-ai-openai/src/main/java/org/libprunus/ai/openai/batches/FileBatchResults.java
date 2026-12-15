package org.libprunus.ai.openai.batches;

import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.openai.responses.ResponsesMemberRequests;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.BatchProtocol.ExactObject;
import org.libprunus.ai.protocol.BatchProtocol.Locator;
import org.libprunus.ai.protocol.BatchProtocol.MemberDecoding;
import org.libprunus.ai.protocol.BatchProtocol.MemberResult;
import org.libprunus.ai.protocol.BatchProtocol.ResultDecoder;
import org.libprunus.ai.protocol.TransportExchange.ResponseHead;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.core.bytes.Bytes;

final class FileBatchResults implements ResultDecoder {

    private final @Nullable ExactObject verified;
    private final JsonRecordReader reader;
    private final Function<CustomId, Optional<MemberDecoding>> members;
    private final ResponsesMemberRequests replies;

    FileBatchResults(
            ReceptionLimits reception,
            ResponsesMemberRequests replies,
            ResponseHead head,
            ExactObject original,
            Function<CustomId, Optional<MemberDecoding>> members) {
        verified = head.status() == 200 && original.locator() instanceof Locator.Immutable ? original : null;
        reader = JsonRecordReader.open(reception);
        this.members = members;
        this.replies = replies;
    }

    @Override
    public Optional<ExactObject> verifiedObject() {
        return Optional.ofNullable(verified);
    }

    @Override
    public Optional<MemberResult> decode(Bytes record) {
        return BatchMemberResponse.read(record, reader, ConstructionBounds.PROFILE, members)
                .flatMap(row -> replies.read(row.body().cursor(), row.decoding().format())
                        .map(reply -> new MemberResult(
                                row.id(),
                                OriginalObservations.forBatchReply(TransportEvidence.builder()
                                                .status(200)
                                                .build())
                                        .answered(reply.answer(), reply.usage()))));
    }

    @Override
    public Optional<Bytes> continuation() {
        return Optional.empty();
    }
}
