package org.libprunus.buildguard.source;

import java.util.Map;
import java.util.Set;

public record PolicyFacts(Set<Symbol> managedConsumers, Map<Symbol, Value> values) {

    public static final FactKey<PolicyFacts> COMPILED =
            new FactKey<>(InputKind.CLASS_FILES, "compiled-constants", "policy-values/v1", PolicyFacts.class);
    public static final FactKey<PolicyFacts> EXPRESSIONS =
            new FactKey<>(InputKind.JAVA_SOURCE, "constant-expressions", "policy-expressions/v1", PolicyFacts.class);
    public static final FactKey<PolicyFacts> GENERATED =
            new FactKey<>(InputKind.TEXT_BUILD, "generation-provenance", "policy-origins/v1", PolicyFacts.class);

    public record Value(String canonicalValue, Set<Symbol> valueSources) {}
}
