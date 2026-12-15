package org.libprunus.ai.openai.batches;

import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.protocol.BatchProtocol.MemberDecoding;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonTokenRange;

record BatchMemberResponse(CustomId id, MemberDecoding decoding, JsonTokenRange body) {

    static Optional<BatchMemberResponse> read(
            Bytes line,
            JsonRecordReader reader,
            ConstructionBounds bounds,
            Function<CustomId, Optional<MemberDecoding>> members) {
        var result = reader.read(line, BatchMemberResponse::envelope);
        if (!(result instanceof JsonRecordReader.Result.Accepted<Envelope> accepted)) {
            return Optional.empty();
        }
        Envelope envelope = accepted.value();
        CustomId id;
        try {
            id = new CustomId(envelope.id(), bounds);
        } catch (IllegalArgumentException invalidId) {
            return Optional.empty();
        }
        return members.apply(id).map(decoding -> new BatchMemberResponse(id, decoding, envelope.body()));
    }

    private static Envelope envelope(JsonCursor cursor) {
        requireToken(cursor.next() && cursor.token() == JsonToken.START_OBJECT);
        String id = null;
        JsonTokenRange body = null;
        boolean noError = false;
        while (cursor.next() && cursor.token() == JsonToken.MEMBER_NAME) {
            String name = cursor.text();
            requireToken(cursor.next());
            switch (name) {
                case "custom_id" -> {
                    requireToken(cursor.token() == JsonToken.STRING);
                    id = cursor.text();
                }
                case "response" -> body = responseBody(cursor);
                case "error" -> {
                    requireToken(cursor.token() == JsonToken.NULL);
                    noError = true;
                }
                default -> requireToken(cursor.skipValue());
            }
        }
        if (id == null || body == null || !noError || cursor.token() != JsonToken.END_OBJECT) {
            throw new ProjectionFailure();
        }
        return new Envelope(id, body);
    }

    private static JsonTokenRange responseBody(JsonCursor cursor) {
        requireToken(cursor.token() == JsonToken.START_OBJECT);
        @Nullable JsonTokenRange body = null;
        boolean success = false;
        while (cursor.next() && cursor.token() == JsonToken.MEMBER_NAME) {
            String name = cursor.text();
            requireToken(cursor.next());
            switch (name) {
                case "status_code" -> {
                    requireToken(cursor.token() == JsonToken.NUMBER && "200".equals(cursor.text()));
                    success = true;
                }
                case "body" -> {
                    requireToken(cursor.token() == JsonToken.START_OBJECT);
                    body = cursor.retainValue();
                    requireToken(body != null);
                }
                default -> requireToken(cursor.skipValue());
            }
        }
        if (!success || body == null || cursor.token() != JsonToken.END_OBJECT) {
            throw new ProjectionFailure();
        }
        return body;
    }

    private static void requireToken(boolean accepted) {
        if (!accepted) {
            throw new ProjectionFailure();
        }
    }

    private record Envelope(String id, JsonTokenRange body) {}
}
