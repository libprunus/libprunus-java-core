package org.libprunus.ai.openai.batches;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.openai.responses.ResponsesWire;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.RefusalReason;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.BatchProtocol.AcceptedObject;
import org.libprunus.ai.protocol.BatchProtocol.ExactObject;
import org.libprunus.ai.protocol.BatchProtocol.Locator;
import org.libprunus.ai.protocol.BatchProtocol.OriginalWrite;
import org.libprunus.ai.protocol.BatchProtocol.StatusResponse;
import org.libprunus.ai.protocol.BatchProtocol.SubmissionMatch;
import org.libprunus.ai.protocol.BatchProtocol.WriteResponse;
import org.libprunus.ai.protocol.TransportExchange.ResponseHead;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonToken;

final class FileBatchReplies {

    private final JsonRecordReader reader;

    FileBatchReplies(ReceptionLimits reception) {
        reader = JsonRecordReader.open(reception);
    }

    WriteResponse classifyWrite(OriginalWrite original, ResponseHead head, Bytes body) {
        var fields = fields(head, body);
        if (fields != null) {
            var match = switch (original) {
                case OriginalWrite.Upload upload -> uploaded(upload, fields, body);
                case OriginalWrite.Creation creation -> created(creation, fields);
            };
            if (match != null) {
                return new WriteResponse.Accepted(match);
            }
        }
        return refusal(head);
    }

    private static WriteResponse refusal(ResponseHead head) {
        int status = head.status();
        if (status == 429) {
            return head.retryAfter()
                    .<WriteResponse>map(delay ->
                            new WriteResponse.TurnedAway(OriginalObservations.forBatchReply(TransportEvidence.builder()
                                            .status(status)
                                            .retryAfter(delay)
                                            .build())
                                    .turnedAway(delay)))
                    .orElseGet(() -> new WriteResponse.Uncertain(transport(head)));
        }
        var reason = rejection(status);
        if (reason == null) {
            return new WriteResponse.Uncertain(transport(head));
        }
        return new WriteResponse.Refused(OriginalObservations.forBatchReply(
                        TransportEvidence.builder().status(status).build())
                .refused(reason));
    }

    private static @Nullable RefusalReason rejection(int status) {
        return switch (status) {
            case 400, 422 -> RefusalReason.INVALID_REQUEST;
            case 401 -> RefusalReason.AUTHENTICATION;
            case 402 -> RefusalReason.BILLING;
            case 403 -> RefusalReason.PERMISSION;
            case 404 -> RefusalReason.MODEL_OR_RESOURCE_UNAVAILABLE;
            case 409 -> RefusalReason.CONFLICT;
            case 413 -> RefusalReason.TOO_LARGE;
            default -> null;
        };
    }

    StatusResponse status(ResponseHead head, Bytes body) {
        var fields = fields(head, body);
        var bound = fields == null ? null : bound(fields);
        return bound == null ? new StatusResponse.Unavailable() : bound;
    }

    // The provider acknowledges a file ID. Generation and eligibility belong to the original receipt.
    Optional<RemoteFileId> deletedFile(ResponseHead head, Bytes body) {
        var fields = fields(head, body);
        if (fields != null
                && ObjectKind.of(string(fields, "object")) == ObjectKind.FILE
                && fields.get("deleted") instanceof Scalar deleted
                && deleted.token() == JsonToken.TRUE) {
            var id = string(fields, "id");
            if (id != null) {
                try {
                    return Optional.of(new RemoteFileId(id));
                } catch (IllegalArgumentException invalid) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    private @Nullable Map<String, Scalar> fields(ResponseHead head, Bytes body) {
        if (!jsonSuccess(head)) {
            return null;
        }
        var result = reader.read(body, FileBatchReplies::scalars);
        return result instanceof JsonRecordReader.Result.Accepted<Map<String, Scalar>> accepted
                ? accepted.value()
                : null;
    }

    private static @Nullable SubmissionMatch uploaded(
            OriginalWrite.Upload upload, Map<String, Scalar> fields, Bytes body) {
        var id = string(fields, "id");
        if (id == null
                || ObjectKind.of(string(fields, "object")) != ObjectKind.FILE
                || !FileBatchRequests.BATCH_PURPOSE.equals(string(fields, "purpose"))
                || !FileBatchRequests.UPLOAD_NAME.equals(string(fields, "filename"))) {
            return null;
        }
        try {
            var file = new RemoteFileId(id);
            return new SubmissionMatch(
                    upload.identity(),
                    new AcceptedObject.File(
                            file, upload.fileDigest(), new ExactObject(file, new Locator.Immutable()), body));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static @Nullable SubmissionMatch created(OriginalWrite.Creation creation, Map<String, Scalar> fields) {
        var id = string(fields, "id");
        if (id == null
                || ObjectKind.of(string(fields, "object")) != ObjectKind.BATCH
                || !creation.input().text().equals(string(fields, "input_file_id"))
                || !ResponsesWire.PATH.equals(string(fields, "endpoint"))
                || !FileBatchRequests.COMPLETION_WINDOW.equals(string(fields, "completion_window"))) {
            return null;
        }
        try {
            return new SubmissionMatch(
                    creation.identity(), new AcceptedObject.Container(new RemoteBatchId(id), creation.input()));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static @Nullable StatusResponse bound(Map<String, Scalar> fields) {
        var id = string(fields, "id");
        var input = string(fields, "input_file_id");
        var state = BatchState.of(string(fields, "status"));
        if (id == null
                || input == null
                || state == null
                || ObjectKind.of(string(fields, "object")) != ObjectKind.BATCH
                || !ResponsesWire.PATH.equals(string(fields, "endpoint"))
                || !FileBatchRequests.COMPLETION_WINDOW.equals(string(fields, "completion_window"))
                || !fileReference(fields, "output_file_id")
                || !fileReference(fields, "error_file_id")) {
            return null;
        }
        try {
            var batch = new RemoteBatchId(id);
            var file = new RemoteFileId(input);
            return switch (state) {
                case VALIDATING, IN_PROGRESS, FINALIZING, CANCELLING -> new StatusResponse.Pending(batch, file);
                case COMPLETED, EXPIRED, CANCELLED -> released(batch, file, fields, state);
                case FAILED -> new StatusResponse.Failed(batch, file, providerState(state));
            };
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static @Nullable StatusResponse released(
            RemoteBatchId batch, RemoteFileId input, Map<String, Scalar> fields, BatchState state) {
        var result = object(fields, "output_file_id");
        var error = object(fields, "error_file_id");
        if (result.isPresent() || error.isPresent()) {
            return new StatusResponse.Ready(batch, input, result, error);
        }
        return state == BatchState.COMPLETED ? null : new StatusResponse.Failed(batch, input, providerState(state));
    }

    private static Optional<ExactObject> object(Map<String, Scalar> fields, String name) {
        var id = string(fields, name);
        return id == null
                ? Optional.empty()
                : Optional.of(new ExactObject(new RemoteFileId(id), new Locator.Immutable()));
    }

    private static boolean fileReference(Map<String, Scalar> fields, String name) {
        return !(fields.get(name) instanceof Scalar scalar)
                || scalar.token() == JsonToken.STRING
                || scalar.token() == JsonToken.NULL;
    }

    private static TransportEvidence providerState(BatchState state) {
        return TransportEvidence.builder()
                .status(200)
                .providerCode(state.spelling)
                .build();
    }

    private static TransportEvidence transport(ResponseHead head) {
        var evidence = TransportEvidence.builder().status(head.status());
        if (head.status() >= 200 && head.status() < 300) {
            evidence.problems(Set.of(ObservationProblem.RESPONSE_INVALID));
        }
        return evidence.build();
    }

    private static boolean jsonSuccess(ResponseHead head) {
        if (head.status() != 200) {
            return false;
        }
        boolean json = false;
        for (var header : head.headers()) {
            if ("Content-Type".equalsIgnoreCase(header.name())) {
                if (json || !"application/json".equalsIgnoreCase(header.value())) {
                    return false;
                }
                json = true;
            }
        }
        return json;
    }

    private enum ObjectKind {
        FILE("file"),
        BATCH("batch");

        private static final Map<String, ObjectKind> BY_SPELLING = spellings(values());

        private final String spelling;

        ObjectKind(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable ObjectKind of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }

        private static Map<String, ObjectKind> spellings(ObjectKind[] kinds) {
            var byName = new HashMap<String, ObjectKind>();
            for (var kind : kinds) {
                byName.put(kind.spelling, kind);
            }
            return Map.copyOf(byName);
        }
    }

    private enum BatchState {
        VALIDATING("validating"),
        IN_PROGRESS("in_progress"),
        FINALIZING("finalizing"),
        CANCELLING("cancelling"),
        COMPLETED("completed"),
        EXPIRED("expired"),
        CANCELLED("cancelled"),
        FAILED("failed");

        private static final Map<String, BatchState> BY_SPELLING = spellings(values());

        private final String spelling;

        BatchState(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable BatchState of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }

        private static Map<String, BatchState> spellings(BatchState[] states) {
            var byName = new HashMap<String, BatchState>();
            for (var state : states) {
                byName.put(state.spelling, state);
            }
            return Map.copyOf(byName);
        }
    }

    private record Scalar(JsonToken token, String text) {}

    private static Map<String, Scalar> scalars(JsonCursor cursor) {
        if (!cursor.next() || cursor.token() != JsonToken.START_OBJECT) {
            throw new ProjectionFailure();
        }
        var fields = new HashMap<String, Scalar>();
        while (cursor.next() && cursor.token() == JsonToken.MEMBER_NAME) {
            String name = cursor.text();
            if (!cursor.next()) {
                throw new ProjectionFailure();
            }
            JsonToken token = cursor.token();
            fields.put(name, new Scalar(token, token == JsonToken.STRING ? cursor.text() : ""));
            if ((token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) && !cursor.skipValue()) {
                throw new ProjectionFailure();
            }
        }
        if (cursor.token() != JsonToken.END_OBJECT) {
            throw new ProjectionFailure();
        }
        return fields;
    }

    private static @Nullable String string(Map<String, Scalar> fields, String name) {
        return fields.get(name) instanceof Scalar scalar && scalar.token() == JsonToken.STRING ? scalar.text() : null;
    }
}
