package org.libprunus.ai.openai.batches;

import static org.libprunus.ai.construction.Validation.WIRE;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.libprunus.ai.catalog.RetentionMechanism;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.openai.responses.ResponsesWire;
import org.libprunus.ai.protocol.BatchProtocol.ExactObject;
import org.libprunus.ai.protocol.BatchProtocol.Locator;
import org.libprunus.ai.protocol.BatchProtocol.UploadFraming;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.Header;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class FileBatchRequests {

    static final String COMPLETION_WINDOW = "24h";
    static final String UPLOAD_NAME = "input.jsonl";
    static final String BATCH_PURPOSE = "batch";
    private static final String BATCHES = "/v1/batches";
    private static final String FILES = "/v1/files";
    private static final String FILE_PART = "Content-Disposition: form-data; name=\"file\"; filename=\"" + UPLOAD_NAME
            + "\"\r\n" + "Content-Type: application/jsonl\r\n\r\n";
    private static final Bytes PURPOSE_PART =
            ascii("Content-Disposition: form-data; name=\"purpose\"\r\n\r\n" + BATCH_PURPOSE);
    private static final Pattern BOUNDARY = Pattern.compile("[A-Za-z0-9-]{1,70}");
    private static final Bytes EMPTY = Bytes.copyOf(new byte[0]);
    private static final Bytes FILE_HEADERS = ascii(FILE_PART);

    private final ConstructionBounds bounds;
    private final int requestBytes;

    FileBatchRequests(RouteConstraints route, ConstructionBounds bounds) {
        this.bounds = ConstructionBounds.requireBounds(bounds);
        WIRE.requireCondition(
                route.batch().isPresent(),
                "file batch limits",
                RefusalRule.CONSTRAINT,
                "File batch limits are required");
        WIRE.requireCondition(
                route.retention().mechanisms().containsKey(RetentionMechanism.REMOTE_FILE),
                "remote file retention",
                RefusalRule.CONSTRAINT,
                "Remote file retention facts are required");
        requestBytes = Math.toIntExact(Math.min(route.transport().encodedRequestBytes(), Bytes.MAXIMUM_SIZE));
    }

    BlockEncoding encodeMember(CustomId id, FrozenRequest request, int maximumBytes) {
        if (request.method() != HttpMethod.POST || !ResponsesWire.PATH.equals(request.path())) {
            return BlockEncoding.Problem.BINDING_MISMATCH;
        }
        var headers = request.headers();
        if (headers.size() != 1
                || !"Content-Type".equalsIgnoreCase(headers.getFirst().name())
                || !"application/json".equalsIgnoreCase(headers.getFirst().value())) {
            return BlockEncoding.Problem.INVALID;
        }
        return encodeMember(id, request.body(), maximumBytes);
    }

    private BlockEncoding encodeMember(CustomId id, Bytes responsesBody, int maximumBytes) {
        int cap = Math.min(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, Math.min(maximumBytes, requestBytes));
        if (cap <= 0 || responsesBody.size() > cap) {
            return BlockEncoding.Problem.TOO_LARGE;
        }
        var writer = JsonWriter.ordinary(cap, JsonOutput.bytes(cap));
        writer.emit(JsonToken.START_OBJECT, null);
        if (!field(writer, "custom_id", id.text())
                || !field(writer, "method", "POST")
                || !field(writer, "url", ResponsesWire.PATH)
                || !writer.emit(JsonToken.MEMBER_NAME, "body")) {
            return BlockEncoding.Problem.TOO_LARGE;
        }
        var reader = JsonReader.open(responsesBody, new JsonLimits(cap, cap));
        var cursor = reader.cursor();
        if (!cursor.next() || cursor.token() != JsonToken.START_OBJECT) {
            reader.finish();
            return BlockEncoding.Problem.INVALID;
        }
        boolean fits;
        int depth = 0;
        boolean streamValue = false;
        do {
            JsonToken token = cursor.token();
            if (streamValue && token != JsonToken.FALSE) {
                reader.finish();
                return BlockEncoding.Problem.INVALID;
            }
            streamValue = false;
            fits = switch (token) {
                case MEMBER_NAME -> {
                    String name = cursor.text();
                    streamValue = depth == 1 && "stream".equals(name);
                    yield writer.emit(token, name);
                }
                case STRING, NUMBER -> writer.emit(token, cursor.text());
                case START_OBJECT, START_ARRAY -> {
                    depth++;
                    yield writer.emit(token, null);
                }
                case END_OBJECT, END_ARRAY -> {
                    depth--;
                    yield writer.emit(token, null);
                }
                case TRUE, FALSE, NULL -> writer.emit(token, null);
            };
        } while (fits && cursor.next());
        if (!fits) {
            return BlockEncoding.from(writer.finish());
        }
        if (!(reader.finish() instanceof JsonReadResult.Accepted)) {
            return BlockEncoding.Problem.INVALID;
        }
        writer.emit(JsonToken.END_OBJECT, null);
        return BlockEncoding.from(writer.finish());
    }

    UploadFraming uploadFraming(String boundary) {
        if (!BOUNDARY.matcher(boundary).matches()) {
            throw WIRE.invalid(RefusalRule.INVALID_SYNTAX, "multipart boundary", "Invalid multipart boundary");
        }
        var target = post(FILES, "multipart/form-data; boundary=" + boundary, EMPTY);
        return new UploadFraming(target, FILE_HEADERS, Optional.of(PURPOSE_PART));
    }

    FrozenRequest encodeCreation(RemoteFileId original) {
        var writer = JsonWriter.ordinary(requestBytes, JsonOutput.bytes(requestBytes));
        writer.emit(JsonToken.START_OBJECT, null);
        if (!field(writer, "input_file_id", original.text())
                || !field(writer, "endpoint", ResponsesWire.PATH)
                || !field(writer, "completion_window", COMPLETION_WINDOW)) {
            throw tooLarge();
        }
        writer.emit(JsonToken.END_OBJECT, null);
        return post(BATCHES, "application/json", written(writer));
    }

    FrozenRequest encodeStatus(RemoteBatchId original) {
        return get(BATCHES + "/" + segment(original.text(), "remote batch id"));
    }

    FrozenRequest encodeRead(ExactObject object) {
        return get(file(object) + "/content");
    }

    FrozenRequest encodeCleanup(ExactObject object) {
        return FrozenRequest.builder(bounds)
                .method(HttpMethod.DELETE)
                .path(file(object))
                .headers(List.of())
                .body(EMPTY)
                .build();
    }

    private static String file(ExactObject object) {
        if (!(object.locator() instanceof Locator.Immutable)) {
            throw WIRE.invalid(RefusalRule.BINDING, "object locator", "Files objects are addressed by identifier only");
        }
        return FILES + "/" + segment(object.id().text(), "remote file id");
    }

    // A provider ID occupies one segment, so separators are refused before the exact UTF-8 encoding.
    private static String segment(String id, String subject) {
        if (id.isEmpty()
                || id.equals(".")
                || id.equals("..")
                || id.indexOf('/') >= 0
                || id.indexOf('\\') >= 0
                || id.indexOf('%') >= 0
                || id.codePoints().anyMatch(Character::isISOControl)) {
            throw WIRE.invalid(RefusalRule.INVALID_SYNTAX, subject, "Invalid path segment");
        }
        return URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private FrozenRequest get(String path) {
        return FrozenRequest.builder(bounds)
                .method(HttpMethod.GET)
                .path(path)
                .headers(List.of())
                .body(EMPTY)
                .build();
    }

    private FrozenRequest post(String path, String contentType, Bytes body) {
        var type =
                Header.builder(bounds).name("Content-Type").value(contentType).build();
        return FrozenRequest.builder(bounds)
                .method(HttpMethod.POST)
                .path(path)
                .headers(List.of(type))
                .body(body)
                .build();
    }

    private static boolean field(JsonWriter writer, String name, String value) {
        return writer.emit(JsonToken.MEMBER_NAME, name) && writer.emit(JsonToken.STRING, value);
    }

    private static Bytes written(JsonWriter writer) {
        if (writer.finish() instanceof JsonWriteResult.Written written) {
            return written.utf8();
        }
        throw tooLarge();
    }

    private static Bytes ascii(String text) {
        return Bytes.copyOf(text.getBytes(StandardCharsets.US_ASCII));
    }

    private static IllegalArgumentException tooLarge() {
        return WIRE.invalid(RefusalRule.LIMIT_EXCEEDED, "file batch request", "File batch request exceeds its limit");
    }
}
