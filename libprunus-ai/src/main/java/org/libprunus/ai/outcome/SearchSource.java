package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

/** Readable facts of one discovery, independent of whether the answer cited it. */
public record SearchSource(String type, ReportedUrl url, Text title, Text content, Map<String, Text> supplements) {
    private static final Set<String> SUPPLEMENTS = Set.of("text", "snippet", "summary", "description", "page_age");
    private static final Absent ABSENT = new Absent();
    private static final Null NULL = new Null();

    public sealed interface Text permits Absent, Null, Value {
        @NotApi
        static Text reported(@Nullable JsonValue value) {
            if (value instanceof JsonString text) return new Value(text.value());
            return value instanceof JsonNull ? NULL : ABSENT;
        }
    }

    public record Absent() implements Text {}

    public record Null() implements Text {}

    public record Value(String text) implements Text {
        public Value {
            ReportedText.require(text, "source text");
        }

        @Override
        public String toString() {
            return "Source text";
        }
    }

    public SearchSource(String type, ReportedUrl url) {
        this(type, url, ABSENT, ABSENT, Map.of());
    }

    public SearchSource {
        ReportedText.require(type, "search source type");
        BuilderLifecycle.require(url, "reported source url state", OUTCOME);
        BuilderLifecycle.require(title, "reported source title state", OUTCOME);
        BuilderLifecycle.require(content, "reported source content state", OUTCOME);
        BuilderLifecycle.require(supplements, "source supplements", OUTCOME, PLURAL);
        if (supplements.size() > SUPPLEMENTS.size()) throw invalidSupplements();
        supplements = OUTCOME.copyOf(supplements, "source supplements");
        for (var entry : supplements.entrySet()) {
            if (!SUPPLEMENTS.contains(entry.getKey()) || entry.getValue() instanceof Absent) {
                throw invalidSupplements();
            }
        }
    }

    private static IllegalArgumentException invalidSupplements() {
        return OUTCOME.invalid(RefusalRule.CONSTRAINT, "source supplements", "Invalid source supplements");
    }

    /** Only individual readable fields may leave the provider's continuation payload. */
    @NotApi
    public static SearchSource reported(String type, ReportedUrl url, JsonObject source) {
        Text title = ABSENT;
        Text content = ABSENT;
        var supplements = new LinkedHashMap<String, Text>();
        for (var member : source.members()) {
            var name = member.name();
            switch (name) {
                case "title" -> title = Text.reported(member.value());
                case "content" -> content = Text.reported(member.value());
                default -> {
                    if (SUPPLEMENTS.contains(name)) {
                        Text value = Text.reported(member.value());
                        if (!(value instanceof Absent)) supplements.put(name, value);
                    }
                }
            }
        }
        return title instanceof Absent && content instanceof Absent && supplements.isEmpty()
                ? new SearchSource(type, url)
                : new SearchSource(type, url, title, content, supplements);
    }

    @Override
    public String toString() {
        return "Search source";
    }
}
