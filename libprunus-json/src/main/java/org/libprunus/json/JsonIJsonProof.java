package org.libprunus.json;

public final class JsonIJsonProof {
    enum Rule {
        BINARY64_V1,
        EXACT_V1
    }

    public record Measurements(long written, long bytes, int depth, long members, long items) {}

    private final JsonValue root;
    private final Rule rule;
    private final Measurements measures;

    JsonIJsonProof(JsonValue root, Rule rule, Measurements measures) {
        this.root = root;
        this.rule = rule;
        this.measures = measures;
    }

    JsonValue root() {
        return root;
    }

    public Measurements measures() {
        return measures;
    }

    boolean covers(JsonLimits limits, Rule requested) {
        return requested == rule
                && measures.depth <= limits.maxContainerDepth()
                && measures.written <= limits.maxWrittenCodePoints();
    }
}
