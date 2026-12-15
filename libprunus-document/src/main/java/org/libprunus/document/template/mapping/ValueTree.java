package org.libprunus.document.template.mapping;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.json.JsonValue;

public final class ValueTree {
    final java.util.Optional<org.libprunus.document.rendering.Renderings.Selection> presentation;
    final JsonValue root;
    final List<PositionFact> facts;
    final List<PositionIntent> intents;
    final MappingLimits limits;
    final @Nullable ValuePosition overflow;

    private ValueTree(Builder builder) {
        root = builder.root;
        presentation = builder.presentation;
        limits = builder.limits;
        overflow = builder.overflow();
        facts = overflow == null ? List.copyOf(builder.facts) : List.of();
        intents = overflow == null ? List.copyOf(builder.intents) : List.of();
    }

    public static Builder builder(JsonValue root) {
        return new Builder(root);
    }

    public static final class Builder {
        private java.util.Optional<org.libprunus.document.rendering.Renderings.Selection> presentation =
                java.util.Optional.empty();
        private final JsonValue root;
        private List<PositionFact> facts = List.of();
        private List<PositionIntent> intents = List.of();
        private MappingLimits limits = MappingLimits.DEFAULT;

        private Builder(JsonValue root) {
            this.root = Objects.requireNonNull(root);
        }

        Builder presentation(java.util.Optional<org.libprunus.document.rendering.Renderings.Selection> selection) {
            presentation = selection;
            return this;
        }

        public Builder facts(List<PositionFact> facts) {
            this.facts = Objects.requireNonNull(facts);
            return this;
        }

        public Builder intents(List<PositionIntent> intents) {
            this.intents = Objects.requireNonNull(intents);
            return this;
        }

        public Builder limits(MappingLimits limits) {
            this.limits = Objects.requireNonNull(limits);
            return this;
        }

        public ValueTree build() {
            return new ValueTree(this);
        }

        private @Nullable ValuePosition overflow() {
            if (facts.size() > limits.maximumFacts)
                return facts.get(limits.maximumFacts).position();
            if (intents.size() > limits.maximumIntents)
                return intents.get(limits.maximumIntents).position();
            long remaining = limits.maximumPositionComponents;
            for (PositionFact fact : facts) {
                ValuePosition position = fact.position();
                if (!fits(position, remaining)) return position;
                remaining -= position.components().size();
            }
            for (PositionIntent intent : intents) {
                ValuePosition position = intent.position();
                if (!fits(position, remaining)) return position;
                remaining -= position.components().size();
            }
            return null;
        }

        private boolean fits(ValuePosition position, long remaining) {
            if (position.components().size() > limits.maximumDepth
                    || position.components().size() > remaining) {
                return false;
            }
            for (var component : position.components()) {
                if (component instanceof ValuePosition.Component.Member member
                        && member.name().length() > limits.maximumNameCharacters) return false;
            }
            return true;
        }
    }
}
