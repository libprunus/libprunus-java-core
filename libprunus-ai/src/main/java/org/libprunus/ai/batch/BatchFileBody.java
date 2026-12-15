package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.BufferOverflowException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;

final class BatchFileBody {

    private static final byte[] LF = {'\n'};

    private BatchFileBody() {}

    static void appendLine(BytesBuilder file, Bytes line) {
        file.append(line.asReadOnlyBuffer());
        file.append(LF, 0, LF.length);
    }

    static FrozenRequest multipart(File file, BatchProtocol profile, int maximumBodyBytes, ConstructionBounds bounds) {
        HexFormat hex = HexFormat.of();
        String hash = hex.formatHex(file.digest.toArray());
        int cap = Math.min(maximumBodyBytes, Bytes.MAXIMUM_SIZE);
        for (int counter = 0; counter <= 15; counter++) {
            String candidate =
                    counter == 0 ? "b-" + hash.substring(0, 4) : "b-" + hash + "-" + hex.toHexDigits((byte) counter);
            var framing = require(profile.uploadFraming(candidate), "batch upload framing", DEFAULT);
            if (!multipartCollision(file.bytes, framing, ascii(candidate))) {
                return assemble(file.bytes, framing, candidate, cap, bounds);
            }
        }
        throw exceeded();
    }

    private static FrozenRequest assemble(
            Bytes file, BatchProtocol.UploadFraming framing, String boundary, int cap, ConstructionBounds bounds) {
        byte[] opening = ascii("--" + boundary + "\r\n");
        byte[] closing = ascii("\r\n--" + boundary + "--\r\n");
        var trailing = framing.trailingPayload();
        long bodyBytes = (long) opening.length
                + framing.partHeaders().size()
                + file.size()
                + (trailing.isPresent() ? 2L + opening.length + trailing.get().size() : 0L)
                + closing.length;
        if (bodyBytes > cap) {
            throw exceeded();
        }
        var body = BytesBuilder.withCapacityHint((int) bodyBytes, cap);
        body.append(opening, 0, opening.length);
        body.append(framing.partHeaders().asReadOnlyBuffer());
        body.append(file.asReadOnlyBuffer());
        if (trailing.isPresent()) {
            body.append(closing, 0, 2);
            body.append(opening, 0, opening.length);
            body.append(trailing.get().asReadOnlyBuffer());
        }
        body.append(closing, 0, closing.length);
        var target = framing.target();
        return FrozenRequest.builder(bounds)
                .method(target.method())
                .path(target.path())
                .headers(target.headers())
                .body(body.seal())
                .build();
    }

    private static boolean multipartCollision(Bytes file, BatchProtocol.UploadFraming framing, byte[] token) {
        int[] borderLengths = new int[token.length];
        for (int index = 1; index < token.length; index++) {
            borderLengths[index] = extendMatch(token, borderLengths, borderLengths[index - 1], token[index]);
        }
        int matched = scan(framing.partHeaders(), token, borderLengths, 0);
        if (matched == token.length || scan(file, token, borderLengths, matched) == token.length) {
            return true;
        }
        var trailing = framing.trailingPayload();
        return trailing.isPresent() && scan(trailing.get(), token, borderLengths, 0) == token.length;
    }

    private static int scan(Bytes part, byte[] token, int[] borderLengths, int matched) {
        var input = part.asReadOnlyBuffer();
        while (input.hasRemaining() && matched < token.length) {
            matched = extendMatch(token, borderLengths, matched, input.get());
        }
        return matched;
    }

    private static int extendMatch(byte[] token, int[] borderLengths, int matched, byte next) {
        while (matched > 0 && token[matched] != next) {
            matched = borderLengths[matched - 1];
        }
        return token[matched] == next ? matched + 1 : matched;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    static Bytes digest(Bytes bytes) {
        MessageDigest digest = newDigest();
        digest.update(bytes.asReadOnlyBuffer());
        return Bytes.copyOf(digest.digest());
    }

    static final class CapacityExceeded extends BufferOverflowException {
        private static final long serialVersionUID = 1L;
    }

    static CapacityExceeded exceeded() {
        return DEFAULT.refused(RefusalRule.LIMIT_EXCEEDED, "batch file body", new CapacityExceeded());
    }

    record File(Bytes bytes, Bytes digest) {}
}
