package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.TEXT;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;
import org.libprunus.core.text.Utf8;

public final class InstructionBindings {

    private static final int ENCODING_BUFFER_BYTES = 8_192;

    private final Map<InstructionVersion, Bytes> bindings;

    private InstructionBindings(Map<InstructionVersion, Bytes> bindings) {
        this.bindings = bindings;
    }

    /** Creates bindings from a manifest, allowing repeated versions with identical bytes. */
    public static InstructionBindings of(List<VersionedText> entries) {
        return of(entries, PROFILE);
    }

    public static InstructionBindings of(List<VersionedText> entries, ConstructionBounds bounds) {
        requireBounds(bounds);
        int count = require(entries, "instruction entries", DEFAULT, PLURAL).size();
        requireItemCount(count, "instruction manifest", bounds.items(), ITEM_COUNT);
        if (count == 0) {
            return new InstructionBindings(Map.of());
        }
        Map<InstructionVersion, Bytes> bindings = HashMap.newHashMap(count);
        int remaining = bounds.manifestUtf8Bytes();
        Utf8.Measured measurement = new Utf8.Measured();
        CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder();
        ByteBuffer buffer = ByteBuffer.allocate(Math.min(remaining, ENCODING_BUFFER_BYTES));
        int remainingEntries = bounds.items();
        for (VersionedText entry : entries) {
            requireItemCount(1, "instruction manifest", remainingEntries, ITEM_COUNT);
            remainingEntries--;
            require(entry, "instruction entry", DEFAULT);
            String text = entry.text();
            int entryBytes = manifestEntryBytes(text, remaining, measurement);
            remaining -= entryBytes;
            Bytes utf8 = encode(text, entryBytes, encoder, buffer);
            Bytes bound = bindings.putIfAbsent(entry.version(), utf8);
            if (bound != null && !bound.equals(utf8)) {
                throw RuleRefusal.refused(
                        RefusalRule.BINDING_CONFLICT,
                        "instruction manifest",
                        new IllegalArgumentException("Instruction version binds different UTF-8 text"));
            }
        }
        return new InstructionBindings(bindings);
    }

    private static Bytes encode(String text, int byteCount, CharsetEncoder encoder, ByteBuffer buffer) {
        BytesBuilder bytes = BytesBuilder.withCapacityHint(byteCount, byteCount);
        CharBuffer input = CharBuffer.wrap(text);
        encoder.reset();
        CoderResult result;
        do {
            result = encoder.encode(input, buffer, true);
            if (result.isError()) {
                throw TEXT.malformedText("text");
            }
            bytes.append(buffer.flip());
            buffer.clear();
        } while (result.isOverflow());
        encoder.flush(buffer);
        bytes.append(buffer.flip());
        buffer.clear();
        return bytes.seal();
    }

    private static int manifestEntryBytes(String text, int budget, Utf8.Measured measurement) {
        if (text.length() > budget) {
            throw manifestTooLarge();
        }
        return switch (Utf8.measureWithin(text, budget, measurement)) {
            case Utf8.Measured measured -> measured.bytes();
            case Utf8.Refused.MALFORMED_UTF16 -> throw TEXT.malformedText("text");
            case Utf8.Refused.BYTE_LIMIT_EXCEEDED -> throw manifestTooLarge();
        };
    }

    private static IllegalArgumentException manifestTooLarge() {
        return DEFAULT.invalid(
                RefusalRule.LIMIT_EXCEEDED,
                "instruction manifest",
                "Instruction manifest exceeds the UTF-8 byte limit");
    }

    @NotApi
    public Optional<Bytes> utf8(InstructionVersion version) {
        return Optional.ofNullable(bindings.get(require(version, "instruction version", DEFAULT)));
    }
}
