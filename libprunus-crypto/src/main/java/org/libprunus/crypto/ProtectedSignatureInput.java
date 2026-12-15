package org.libprunus.crypto;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmIdentifier;

/** Frames an algorithm-only protected header and detached content for composite signing. */
public final class ProtectedSignatureInput {
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private ProtectedSignatureInput() {}

    /** Supply the admitted dotted OID from a trusted key binding. */
    public static String header(AlgorithmIdentifier algorithm) {
        String json = "{\"alg\":\"" + algorithm.oid() + "\"}";
        return ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    /** Supply the generated header or the received segment already matched to that header. */
    public static byte[] signingInput(String protectedHeader, byte[] content) {
        String input = protectedHeader + "." + ENCODER.encodeToString(content);
        return input.getBytes(StandardCharsets.US_ASCII);
    }
}
