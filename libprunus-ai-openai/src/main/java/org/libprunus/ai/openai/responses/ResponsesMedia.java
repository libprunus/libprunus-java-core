package org.libprunus.ai.openai.responses;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.libprunus.ai.openai.responses.ResponsesJson.encode;
import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.object;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import org.libprunus.ai.catalog.MediaKind;
import org.libprunus.ai.request.InlineMedia;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class ResponsesMedia {
    private ResponsesMedia() {}

    static void media(ResponsesRequest.Basis basis, List<InlineMedia> values, List<JsonValue> input) {
        if (values.isEmpty()) {
            return;
        }
        long budget = basis.maximumBytes()
                - encode(new JsonArray(input), basis.maximumBytes()).size();
        for (int index = 0; index < values.size(); index++) {
            var media = values.get(index);
            var kind = MediaKind.forMime(media.type().mime());
            if (kind == null || !basis.model().toolsAndOutput().media().contains(kind)) {
                throw new IllegalArgumentException("Unsupported Responses media");
            }
            if (!sha256(media.content()).equals(media.contentHash())) {
                throw new IllegalArgumentException("Responses media identity mismatch");
            }
            String prefix = "data:" + kind.mime() + ";base64,";
            long cost = 4L * ((media.content().size() + 2L) / 3)
                    + encode(mediaMessage(kind, index, prefix), basis.maximumBytes())
                            .size();
            if (cost > budget) {
                throw new IllegalArgumentException("Responses media " + index + " exceeds the request budget");
            }
            budget -= cost;
            input.add(mediaMessage(kind, index, prefix + base64(media.content())));
        }
    }

    static JsonObject mediaMessage(MediaKind kind, int index, String dataUrl) {
        JsonObject part = switch (kind) {
            case PNG, JPEG -> object(field("type", "input_image"), field("image_url", dataUrl));
            case PDF ->
                object(
                        field("type", "input_file"),
                        field("filename", "media-" + (index + 1) + ".pdf"),
                        field("file_data", dataUrl));
        };
        return object(field("role", "user"), new JsonMember("content", new JsonArray(List.of(part))));
    }

    static String base64(Bytes content) {
        return UTF_8.decode(Base64.getEncoder().encode(content.asReadOnlyBuffer()))
                .toString();
    }

    private static Bytes sha256(Bytes content) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(content.asReadOnlyBuffer());
            return Bytes.copyOf(hash.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
