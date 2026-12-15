package org.libprunus.document.template;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.libprunus.document.rendering.RenderIntent;
import org.libprunus.document.rendering.RenderingBudgets;
import org.libprunus.document.rendering.Renderings;
import org.libprunus.document.rendering.ScalarKind;
import org.libprunus.json.JsonObject;

public final class TemplateContract {
    private TemplateContract() {}

    public enum TemplateSyntax {
        LITERAL_SUFFIX,
        SCALAR_LIST;

        public static final TemplateSyntax CURRENT = SCALAR_LIST;
    }

    public record Condition(String key, Optional<String> variant) {
        public static Optional<Condition> parse(String marker) {
            if (!marker.startsWith("?")) return Optional.empty();
            int separator = marker.indexOf('=');
            return Optional.of(
                    separator < 0
                            ? new Condition(marker.substring(1), Optional.empty())
                            : new Condition(
                                    marker.substring(1, separator), Optional.of(marker.substring(separator + 1))));
        }

        public static String end(String marker) {
            return parse(marker).map(condition -> "?" + condition.key()).orElse(marker);
        }

        public String marker() {
            return "?" + key + variant.map(name -> "=" + name).orElse("");
        }
    }

    public sealed interface Field {
        String name();

        record Scalar(String name) implements Field {}

        record ScalarList(String name) implements Field {}

        record Conditional(Condition condition, List<String> members) implements Field {
            public Conditional {
                members = List.copyOf(members);
            }

            @Override
            public String name() {
                return condition.marker();
            }
        }

        record Part(String name, List<String> members) implements Field {
            public Part {
                members = List.copyOf(members);
            }
        }
    }

    public record FieldDeclaration(List<Field> fields) {
        public FieldDeclaration {
            fields = List.copyOf(fields);
        }

        public <P> List<String> unused(List<PlacedField<P>> placed) {
            var used = new java.util.HashSet<String>();
            for (var field : placed) used.add(field.name());
            return fields.stream()
                    .map(Field::name)
                    .filter(name -> !used.contains(name))
                    .toList();
        }
    }

    public sealed interface Segment {
        record Key(String name) implements Segment {
            public Key {
                Objects.requireNonNull(name);
            }
        }

        record Index(int index) implements Segment {
            public Index {
                if (index < 0) throw new IllegalArgumentException("Negative index");
            }
        }
    }

    public record Position(List<Segment> path) {
        public Position {
            path = List.copyOf(path);
        }
    }

    public enum Purpose {
        INSERTED,
        REPEAT_COUNT,
        EFFECTIVE_INTENT
    }

    public record Use(Position position, Purpose purpose) {}

    public sealed interface Fact {
        Position position();

        record Scalar(Position position, ScalarKind kind, Optional<String> lexical) implements Fact {}

        record Items(Position position, ScalarKind kind) implements Fact {}

        record Hidden(Position position) implements Fact {}

        record Variant(Position position, String selected, List<String> alternatives) implements Fact {
            public Variant {
                alternatives = List.copyOf(alternatives);
            }
        }
    }

    public record Intent(Position position, RenderIntent intent) {}

    public record Allowance(
            long templateBytes,
            long expandedBytes,
            long planUnits,
            long xmlBytes,
            long markdownCharacters,
            long textBytes) {
        public static final Allowance SINGLE = new Allowance(
                Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE);
    }

    public record Consumption(
            List<Use> uses,
            List<String> externalRelationships,
            long templateBytes,
            long expandedBytes,
            long planUnits,
            long plannedXmlBytes,
            long markdownCharacters,
            long textBytes) {
        public Consumption {
            uses = List.copyOf(uses);
            externalRelationships = List.copyOf(externalRelationships);
        }
    }

    @FunctionalInterface
    public interface Writer<F> {
        Optional<F> write(OutputStream target) throws IOException;
    }

    public sealed interface Preparation<F> {
        record Ready<F>(Consumption consumption, Writer<F> writer, Closeable release) implements Preparation<F> {}

        record Refused<F>(F reason) implements Preparation<F> {}
    }

    public record Projection(
            JsonObject defaults,
            JsonObject values,
            List<Fact> facts,
            List<Intent> intents,
            RenderingBudgets budgets,
            Optional<Renderings.Selection> presentation) {
        public Projection {
            facts = List.copyOf(facts);
            intents = List.copyOf(intents);
        }
    }
}
