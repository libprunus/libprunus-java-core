package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public final class CommittedHistory {

    private final @Nullable Issuer issuer;
    private final @Nullable ModelIdentity model;
    private final List<CommittedTurn> turns;
    private final List<Entry> lineage;

    record Entry(CommittedTurn original, Extent extent) {}

    public enum Extent {
        OMITTED,
        LEADING,
        COMPLETE
    }

    public static final class Part {
        private final int ordinal;
        private final CommittedTurn original;
        private final Extent extent;

        private Part(int ordinal, Entry entry) {
            this.ordinal = ordinal;
            original = entry.original();
            extent = entry.extent();
        }

        public Extent extent() {
            return extent;
        }

        public int ordinal() {
            return ordinal;
        }

        public Bytes digest() {
            return original.digest();
        }

        public int encodedBytes() {
            return original.sequence.size();
        }

        public int leadingBytes() {
            return original.leadingBytes;
        }

        public int results() {
            return original.results;
        }

        public Optional<Bytes> source() {
            return original.source;
        }
    }

    public static final class View {
        private final Issuer issuer;
        private final CommittedHistory head;
        private final List<Part> parts;

        private View(Issuer issuer, CommittedHistory head) {
            this.issuer = issuer;
            this.head = head;
            var descriptions = new ArrayList<Part>(head.lineage.size());
            for (var entry : head.lineage) descriptions.add(new Part(descriptions.size(), entry));
            parts = List.copyOf(descriptions);
        }

        public List<Part> parts() {
            return parts;
        }
    }

    public record Retained(Part part, Extent extent) {
        public Retained {
            Objects.requireNonNull(part);
            Objects.requireNonNull(extent);
        }
    }

    public record Selection(View view, List<Retained> retained) {
        public Selection {
            Objects.requireNonNull(view);
            if (retained.size() > view.parts.size()) throw new IllegalArgumentException("Too many retained turns");
            retained = List.copyOf(retained);
        }
    }

    List<Entry> lineage() {
        return lineage;
    }

    @NotApi
    public int originalCount() {
        return lineage.size();
    }

    private CommittedHistory(@Nullable Issuer issuer, @Nullable ModelIdentity model, List<Entry> lineage) {
        this.issuer = issuer;
        this.model = model;
        this.lineage = List.copyOf(lineage);
        var selected = new ArrayList<CommittedTurn>(lineage.size());
        for (var entry : lineage) {
            switch (entry.extent()) {
                case COMPLETE -> selected.add(entry.original());
                case LEADING -> selected.add(entry.original().leading());
                case OMITTED -> {}
            }
        }
        turns = List.copyOf(selected);
    }

    public static CommittedHistory empty() {
        return new CommittedHistory(null, null, List.of());
    }

    Optional<ModelIdentity> model() {
        return Optional.ofNullable(model);
    }

    @NotApi
    public int turnCount() {
        return turns.size();
    }

    @NotApi
    public Bytes turnDigest(int ordinal) {
        return turns.get(ordinal).digest();
    }

    List<CommittedTurn> turns() {
        return turns;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return this == other || issuer == null && other instanceof CommittedHistory history && history.issuer == null;
    }

    @Override
    public int hashCode() {
        return issuer == null ? 0 : super.hashCode();
    }

    @NotApi
    public static final class Issuer {
        private final Function<ModelIdentity, Bytes> semantics;

        public Issuer(Function<ModelIdentity, Bytes> semantics) {
            this.semantics = Objects.requireNonNull(semantics);
        }

        public Bytes semantics(ModelIdentity model) {
            return semantics.apply(model);
        }

        private boolean owns(CommittedHistory history) {
            return history.issuer == null || history.issuer == this;
        }

        public boolean owns(CommittedHistory history, ModelIdentity model) {
            return owns(history) && (history.model == null || model.equals(history.model));
        }

        public Bytes save(CommittedHistory history, ConstructionBounds bounds) {
            if (!owns(require(history, "committed history", DEFAULT))) {
                throw DEFAULT.invalid(
                        RefusalRule.BINDING, "committed history", "History belongs to a different client");
            }
            return HistorySnapshot.save(history, bounds.historySnapshotBytes(), semantics);
        }

        public Optional<CommittedHistory> restore(
                Bytes snapshot, ConstructionBounds bounds, Predicate<Bytes> verified) {
            return HistorySnapshot.restore(snapshot, bounds, verified, semantics)
                    .map(history -> history.model() == null
                            ? empty()
                            : new CommittedHistory(this, history.model(), history.turns()));
        }

        public Optional<View> describe(CommittedHistory history, Optional<Bytes> source) {
            if (!owns(history)) return Optional.empty();
            if (source.isEmpty()) return Optional.of(new View(this, history));
            if (history.lineage.isEmpty() || source.orElseThrow().size() != ConstructionBounds.SHA256_BYTES)
                return Optional.empty();
            var last = history.lineage.getLast();
            if (last.extent() != Extent.COMPLETE || last.original().source.isPresent()) return Optional.empty();
            var bound = new ArrayList<>(history.lineage);
            bound.set(bound.size() - 1, new Entry(last.original().bind(source), last.extent()));
            return Optional.of(new View(this, new CommittedHistory(this, history.model, bound)));
        }

        public Optional<CommittedHistory> select(Selection selection) {
            var view = selection.view();
            var head = view.head;
            if (view.issuer != this || !owns(head) || selection.retained().size() > view.parts.size())
                return Optional.empty();
            var entries = new ArrayList<Entry>(view.parts.size());
            for (var retained : selection.retained()) {
                var part = retained.part();
                if (part.ordinal < entries.size()
                        || part.ordinal >= view.parts.size()
                        || view.parts.get(part.ordinal) != part
                        || retained.extent() == Extent.OMITTED
                        || retained.extent() == Extent.LEADING && part.leadingBytes() == 0) return Optional.empty();
                while (entries.size() < part.ordinal)
                    entries.add(new Entry(view.parts.get(entries.size()).original, Extent.OMITTED));
                entries.add(new Entry(part.original, retained.extent()));
            }
            while (entries.size() < view.parts.size())
                entries.add(new Entry(view.parts.get(entries.size()).original, Extent.OMITTED));
            return Optional.of(entries.equals(head.lineage) ? head : new CommittedHistory(this, head.model, entries));
        }

        public CommittedHistory append(CommittedHistory prior, ModelIdentity model, Bytes sequence, int results) {
            return append(prior, model, new Sequence(sequence, results, 0));
        }

        @NotApi
        public record Sequence(Bytes bytes, int results, int leadingBytes) {
            @Override
            public String toString() {
                return "Committed sequence";
            }
        }

        public CommittedHistory append(CommittedHistory prior, ModelIdentity model, Sequence sequence) {
            if (!owns(prior, model) || sequence.bytes().size() == 0 || sequence.results() < 0) {
                throw new IllegalArgumentException("Invalid committed turn");
            }
            var entries = new ArrayList<Entry>(prior.lineage.size() + 1);
            entries.addAll(prior.lineage);
            entries.add(new Entry(new CommittedTurn(sequence, Optional.empty()), Extent.COMPLETE));
            return new CommittedHistory(this, Objects.requireNonNull(model), entries);
        }

        public List<Bytes> replay(CommittedHistory history, ModelIdentity model) {
            if (!owns(history, model)) {
                throw new IllegalArgumentException("History belongs to a different client or model");
            }
            return history.turns.isEmpty()
                    ? List.of()
                    : history.turns.stream().map(turn -> turn.sequence).toList();
        }
    }
}
