package org.libprunus.document.template.mapping;

import java.util.Objects;
import java.util.Optional;
import org.libprunus.document.rendering.ScalarKind;
import org.libprunus.document.template.TemplateContract;
import org.libprunus.document.template.syntax.ValuePosition;

public sealed interface PositionFact {
    ValuePosition position();

    static ValuePosition internal(TemplateContract.Position at) {
        return new ValuePosition(at.path().stream()
                .<ValuePosition.Component>map(part -> switch (part) {
                    case TemplateContract.Segment.Key key -> new ValuePosition.Component.Member(key.name());
                    case TemplateContract.Segment.Index item -> new ValuePosition.Component.Index(item.index());
                })
                .toList());
    }

    static TemplateContract.Position expose(ValuePosition at) {
        return new TemplateContract.Position(at.components().stream()
                .<TemplateContract.Segment>map(part -> switch (part) {
                    case ValuePosition.Component.Member key -> new TemplateContract.Segment.Key(key.name());
                    case ValuePosition.Component.Index item -> new TemplateContract.Segment.Index(item.index());
                })
                .toList());
    }

    static PositionFact internal(TemplateContract.Fact fact) {
        ValuePosition at = internal(fact.position());
        return switch (fact) {
            case TemplateContract.Fact.Scalar scalar -> new Scalar(at, scalar.kind(), scalar.lexical());
            case TemplateContract.Fact.Items items -> new ScalarList(at, items.kind());
            case TemplateContract.Fact.Hidden ignored -> new Hidden(at);
            case TemplateContract.Fact.Variant variant -> new Variant(at, variant.selected(), variant.alternatives());
        };
    }

    record Scalar(ValuePosition position, ScalarKind kind, Optional<String> lexical) implements PositionFact {
        public Scalar {
            Objects.requireNonNull(position);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(lexical);
        }
    }

    record ScalarList(ValuePosition position, ScalarKind itemKind) implements PositionFact {
        public ScalarList {
            Objects.requireNonNull(position);
            Objects.requireNonNull(itemKind);
        }
    }

    record Variant(ValuePosition position, String selected, java.util.List<String> alternatives)
            implements PositionFact {}

    record Hidden(ValuePosition position) implements PositionFact {
        public Hidden {
            Objects.requireNonNull(position);
        }
    }
}
