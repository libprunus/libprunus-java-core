package org.libprunus.ai.request;

import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.snapshot.SnapshotCodec.HEADER_BYTES;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.snapshot.SnapshotCodec;
import org.libprunus.core.bytes.Bytes;

final class HistorySnapshot {
    private static final int MAGIC = 0x50484953;
    private static final short VERSION = 3;
    private static final SnapshotCodec.EnvelopeFormat FORMAT = new SnapshotCodec.EnvelopeFormat(MAGIC, VERSION);
    private static final byte HISTORY_TAG = 0;
    private static final String ENVELOPE = "history snapshot envelope";
    private static final int MINIMUM_TURN_BYTES = Integer.BYTES * 5;

    private HistorySnapshot() {}

    static Bytes save(CommittedHistory history, int maximum, Function<ModelIdentity, Bytes> semantics) {
        if (maximum <= HEADER_BYTES) {
            throw SnapshotCodec.exceeded(ENVELOPE);
        }
        var output = new SnapshotCodec.Output(maximum - HEADER_BYTES, ENVELOPE);
        output.integer(history.lineage().size());
        history.model().ifPresent(model -> {
            output.model(model);
            output.blob(semantics.apply(model));
        });
        for (var entry : history.lineage()) {
            var turn = entry.original();
            output.integer(entry.extent().ordinal());
            output.integer(turn.leadingBytes);
            output.integer(turn.source.isPresent() ? 1 : 0);
            turn.source.ifPresent(output::blob);
            output.integer(turn.results);
            output.blob(turn.sequence);
        }
        return SnapshotCodec.envelope(FORMAT, HISTORY_TAG, output.seal(), maximum);
    }

    static Optional<Decoded> restore(
            Bytes snapshot,
            ConstructionBounds bounds,
            Predicate<Bytes> verified,
            Function<ModelIdentity, Bytes> semantics) {
        if (snapshot.size() > bounds.historySnapshotBytes()) {
            return rejected(RefusalRule.LIMIT_EXCEEDED, ENVELOPE);
        }
        var decoded = SnapshotCodec.open(snapshot, FORMAT);
        if (decoded.isEmpty()) {
            return rejected(RefusalRule.CONTAINER_FORMAT, ENVELOPE);
        }
        var envelope = decoded.get();
        if (envelope.version() != FORMAT.version()) {
            return rejected(RefusalRule.FORMAT, "history snapshot version");
        }
        if (envelope.tag() != HISTORY_TAG) {
            return rejected(RefusalRule.CONTAINER_FORMAT, ENVELOPE);
        }
        Decoded history;
        try {
            history = read(new SnapshotCodec.Input(envelope.payload(), bounds, ENVELOPE), semantics, bounds);
        } catch (RuntimeException failure) {
            return rejected(RefusalRule.CONTAINER_FORMAT, ENVELOPE);
        }
        boolean genuine;
        try {
            genuine = verified.test(snapshot);
        } catch (RuntimeException failure) {
            return rejected(RefusalRule.AUTHORITY_FAILURE, ENVELOPE);
        }
        return genuine ? Optional.of(history) : rejected(RefusalRule.AUTHORITY_FAILURE, ENVELOPE);
    }

    private static Decoded read(
            SnapshotCodec.Input input, Function<ModelIdentity, Bytes> semantics, ConstructionBounds bounds) {
        int count = input.count();
        if (count > bounds.items()) {
            throw SnapshotCodec.malformed(ENVELOPE);
        }
        ModelIdentity model = count == 0 ? null : input.model();
        if (model != null && !input.blob().equals(semantics.apply(model))) {
            throw SnapshotCodec.malformed(ENVELOPE);
        }
        if (count > input.remaining() / MINIMUM_TURN_BYTES) {
            throw SnapshotCodec.malformed(ENVELOPE);
        }
        var turns = new ArrayList<CommittedHistory.Entry>(count);
        for (int index = 0; index < count; index++) {
            var extent = CommittedHistory.Extent.values()[input.count()];
            int leading = input.count();
            var source = switch (input.count()) {
                case 0 -> Optional.<Bytes>empty();
                case 1 -> Optional.of(input.blob());
                default -> throw SnapshotCodec.malformed(ENVELOPE);
            };
            if (source.filter(key -> key.size() != ConstructionBounds.SHA256_BYTES)
                            .isPresent()
                    || extent == CommittedHistory.Extent.LEADING && leading == 0)
                throw SnapshotCodec.malformed(ENVELOPE);
            int results = input.count();
            var sequence = input.blob();
            if (results > bounds.items() || sequence.size() == 0) {
                throw SnapshotCodec.malformed(ENVELOPE);
            }
            var original = new CommittedHistory.Issuer.Sequence(sequence, results, leading);
            turns.add(new CommittedHistory.Entry(new CommittedTurn(original, source), extent));
        }
        if (input.remaining() != 0) {
            throw SnapshotCodec.malformed(ENVELOPE);
        }
        return new Decoded(model, turns);
    }

    private static Optional<Decoded> rejected(RefusalRule rule, String subject) {
        DEFAULT.logRefusal(rule, subject);
        return Optional.empty();
    }

    record Decoded(@Nullable ModelIdentity model, List<CommittedHistory.Entry> turns) {}
}
