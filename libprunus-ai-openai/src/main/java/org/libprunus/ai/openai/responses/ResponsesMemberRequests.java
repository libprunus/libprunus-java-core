package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.Optional;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.usage.NormalizedUsage;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonObject;

@NotApi
public final class ResponsesMemberRequests {
    private final ResponsesRequest.Basis basis;

    ResponsesMemberRequests(ResponsesRequest.Basis basis) {
        this.basis = basis;
    }

    public FrozenRequest freeze(Generation generation) {
        return ResponsesRequest.member(basis, generation);
    }

    /** Reads one batch member response body; empty when it is not a terminal response of the member's model. */
    public Optional<MemberReply> read(JsonCursor body, AnswerFormat format) {
        var reader = JsonRecordReader.open(basis.constraints().transport().reception());
        JsonObject response;
        try {
            if (!(ResponsesRecord.data(body) instanceof JsonObject root)) {
                return Optional.empty();
            }
            response = root;
        } catch (JsonRecordReader.ProjectionFailure malformed) {
            return Optional.empty();
        }
        var status = ResponsesWireKinds.Status.of(string(response, "status"));
        var error = member(response, "error");
        if (ResponsesWireKinds.ObjectKind.of(string(response, "object")) != ResponsesWireKinds.ObjectKind.RESPONSE
                || !basis.model().remoteModel().equals(string(response, "model"))
                || status == null
                || !status.terminal()
                || error != null && error != JsonNull.NULL) {
            return Optional.empty();
        }
        return Optional.of(new MemberReply(
                ResponsesMemberAnswer.read(response, status, format, reader),
                ResponsesUsage.read(response, ResponsesUsage.SearchBilling.OFF)));
    }

    public record MemberReply(ExecutedAnswer answer, NormalizedUsage usage) {}
}
