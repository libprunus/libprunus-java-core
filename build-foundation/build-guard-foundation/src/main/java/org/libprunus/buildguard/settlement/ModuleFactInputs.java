package org.libprunus.buildguard.settlement;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.libprunus.buildguard.javasource.NativeEnumCases;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.rule.Finding;
import org.libprunus.buildguard.rule.IndexedStaticCheck;
import org.libprunus.buildguard.rule.RuleResult;
import org.libprunus.buildguard.source.ArchiveSurface;
import org.libprunus.buildguard.source.ClassSurface;
import org.libprunus.buildguard.source.DeclarationOrigins;
import org.libprunus.buildguard.source.DevelopmentObjects;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.PartitionFacts;
import org.libprunus.buildguard.source.PartitionFacts.Partition;
import org.libprunus.buildguard.source.PolicyFacts;
import org.libprunus.buildguard.source.ResolvedReferences;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.ModuleTableBindings.FactBinding;

public final class ModuleFactInputs {
    private final String module;
    private final Map<FactKey<?>, JvmFactProducers.Producer<?>> registered;
    private final Map<FactKey<?>, List<FactBinding>> bindings;

    private static final Map<FactKey<?>, JvmFactProducers.Producer<?>> PRODUCERS = producers();

    private static Map<FactKey<?>, JvmFactProducers.Producer<?>> producers() {
        var producers = new HashMap<>(JvmFactProducers.registered());
        for (var key : List.of(
                DevelopmentObjects.FACT,
                ResolvedReferences.CLASSES,
                ArchiveSurface.FACT,
                ClassSurface.CLASSES,
                DeclarationOrigins.FACT,
                PolicyFacts.COMPILED,
                PolicyFacts.EXPRESSIONS,
                PolicyFacts.GENERATED)) {
            producers.put(key, view(key));
        }
        return Map.copyOf(producers);
    }

    private static <T> JvmFactProducers.Producer<T> view(FactKey<T> key) {
        return new JvmFactProducers.Producer<>(key, context -> context.model().view(key.valueType()));
    }

    public ModuleFactInputs(Path moduleDirectory, String module, Set<FactKey<?>> adapterFacts) {
        this.module = module;
        var registry = new HashMap<>(PRODUCERS);
        for (var key : adapterFacts) {
            registry.putIfAbsent(key, view(key));
        }
        registered = Map.copyOf(registry);
        var selected = new LinkedHashMap<FactKey<?>, List<FactBinding>>();
        var producers = registered.keySet();
        ModuleTableBindings.facts(moduleDirectory, module).forEach((id, rows) -> {
            for (var group : rows.stream()
                    .collect(java.util.stream.Collectors.groupingBy(row -> Map.entry(row.input(), row.schemaId())))
                    .entrySet()) {
                var matches = producers.stream()
                        .filter(fact -> fact.input() == group.getKey().getKey()
                                && fact.schemaId().equals(group.getKey().getValue())
                                && fact.producerId().equals(id))
                        .toList();
                if (matches.size() != 1) {
                    throw new IllegalArgumentException(
                            "Missing or ambiguous fact producer " + id + " " + group.getKey());
                }
                var key = matches.getFirst();
                selected.put(key, List.copyOf(group.getValue()));
            }
        });
        bindings = Map.copyOf(selected);
    }

    public <T> PartitionFacts<T> collect(FactKey<T> key, Map<Partition, CheckContext> contexts, Merger merge) {
        var expected = bindings.get(key);
        if (expected == null) {
            throw new IllegalStateException("Missing module fact binding for " + key);
        }
        var rows = new HashMap<FactBinding, CheckContext>();
        for (var row : expected) {
            var partition = new Partition(row.input(), row.partitionKey());
            rows.put(
                    row,
                    java.util.Objects.requireNonNull(contexts.get(partition), () -> "Missing partition " + partition));
        }
        var partitions = expected.stream()
                .map(row -> new Partition(row.input(), row.partitionKey()))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return collect(key, rows, values -> merge.merge(key, partitions, values));
    }

    public interface Merger {
        <T> T merge(FactKey<T> key, Set<Partition> partitions, List<T> values);
    }

    public Map<String, RuleResult> nativeResults(
            Collection<IndexedStaticCheck> rules, Map<Partition, CheckContext> contexts) {
        var id = NativeEnumCases.ID;
        if (rules.stream()
                .noneMatch(rule -> rule.declaration().requiredRuleResults().contains(id))) {
            return Map.of();
        }
        var key = PRODUCERS.keySet().stream()
                .filter(candidate -> candidate.producerId().equals(id))
                .findFirst()
                .orElseThrow();
        var rows = bindings.get(key);
        if (rows == null || rows.isEmpty()) {
            throw new IllegalStateException("Missing native compiler results");
        }
        var findings = new java.util.LinkedHashSet<Finding>();
        for (var row : rows) {
            var context =
                    java.util.Objects.requireNonNull(contexts.get(new Partition(row.input(), row.partitionKey())));
            if (!module.equals(context.module())
                    || context.input() != row.input()
                    || context.sourceSet().orElseThrow() != row.sourceSet()) {
                throw new IllegalStateException("Wrong native compiler partition " + row);
            }
            findings.addAll(context.model().view(NativeEnumCases.class).result().findings());
        }
        return Map.of(id, new RuleResult(id, List.copyOf(findings)));
    }

    public <T> PartitionFacts<T> collect(
            FactKey<T> key, Map<FactBinding, CheckContext> observed, Function<List<T>, T> merge) {
        var expected = bindings.get(key);
        if (expected == null
                || observed.isEmpty()
                || expected.size() != observed.size()
                || !Set.copyOf(expected).equals(observed.keySet())) {
            throw new IllegalStateException("Incomplete production task mapping for " + key);
        }
        var producer = java.util.Objects.requireNonNull(registered.get(key));
        var partitions = new LinkedHashSet<Partition>();
        var values = new HashMap<Partition, T>();
        for (var row : expected) {
            var context = java.util.Objects.requireNonNull(observed.get(row));
            var partition = new Partition(row.input(), row.partitionKey());
            if (!module.equals(context.module())
                    || context.sourceSet().orElseThrow() != row.sourceSet()
                    || !partitions.add(partition)) {
                throw new IllegalStateException("Wrong module, source set or duplicate fact in " + partition);
            }
            values.put(partition, key.valueType().cast(producer.read(context)));
        }
        return new PartitionFacts<>(key, partitions, values, merge);
    }
}
