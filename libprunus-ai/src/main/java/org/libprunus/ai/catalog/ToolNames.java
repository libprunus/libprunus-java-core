package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.SHA256_BYTES;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.nio.ByteBuffer;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
public final class ToolNames {

    private static final String FALLBACK_PREFIX = "tool_";
    private static final String BASE32_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567";
    private static final int GROUP_BITS = 5;
    private static final int GROUP_MASK = (1 << GROUP_BITS) - 1;
    private static final int FALLBACK_LENGTH =
            FALLBACK_PREFIX.length() + Math.ceilDiv(SHA256_BYTES * Byte.SIZE, GROUP_BITS);

    private static final String PROJECTED_NAME = "provider tool name";
    private static final String INVALID_PROJECTED_NAME = "Invalid projected tool name";
    private static final BoundRefusal PROJECTED_NAME_LENGTH =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.UTF16_LENGTH_LIMIT, INVALID_PROJECTED_NAME);

    private ToolNames() {}

    public static void requireProjected(String name, int maximumLength) {
        require(name, PROJECTED_NAME, DEFAULT);
        requireLength(name.length(), PROJECTED_NAME, maximumLength, PROJECTED_NAME_LENGTH);
        DEFAULT.requireNonempty(!name.isEmpty(), PROJECTED_NAME);
        for (int index = 0; index < name.length(); index++) {
            if (!allowed(name.charAt(index))) {
                throw DEFAULT.invalid(RefusalRule.INVALID_SYNTAX, PROJECTED_NAME, INVALID_PROJECTED_NAME);
            }
        }
    }

    static void requireLimit(int maximum) {
        if (maximum < FALLBACK_LENGTH) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT, "tool name limit", "Tool name limit must fit the complete fallback name");
        }
    }

    static String derive(ToolNameInput input, int maximum) {
        String reference = input.reference();
        if (reference.isEmpty()) {
            return fallback(input.contentHash());
        }
        StringBuilder mapped = new StringBuilder(Math.min(reference.length(), maximum));
        for (int index = 0; index < reference.length(); ) {
            if (mapped.length() == maximum) {
                return fallback(input.contentHash());
            }
            int codePoint = reference.codePointAt(index);
            mapped.append(allowed(codePoint) ? (char) codePoint : '_');
            index += Character.charCount(codePoint);
        }
        return mapped.toString();
    }

    private static boolean allowed(int codePoint) {
        return codePoint >= 'A' && codePoint <= 'Z'
                || codePoint >= 'a' && codePoint <= 'z'
                || codePoint >= '0' && codePoint <= '9'
                || codePoint == '-'
                || codePoint == '_';
    }

    private static String fallback(Bytes hash) {
        StringBuilder name = new StringBuilder(FALLBACK_LENGTH).append(FALLBACK_PREFIX);
        ByteBuffer input = hash.asReadOnlyBuffer();
        int bits = 0;
        int remaining = 0;
        while (input.hasRemaining()) {
            bits = (bits << Byte.SIZE) | Byte.toUnsignedInt(input.get());
            remaining += Byte.SIZE;
            while (remaining >= GROUP_BITS) {
                remaining -= GROUP_BITS;
                name.append(BASE32_ALPHABET.charAt((bits >>> remaining) & GROUP_MASK));
            }
        }
        return name.append(BASE32_ALPHABET.charAt((bits << (GROUP_BITS - remaining)) & GROUP_MASK))
                .toString();
    }
}
