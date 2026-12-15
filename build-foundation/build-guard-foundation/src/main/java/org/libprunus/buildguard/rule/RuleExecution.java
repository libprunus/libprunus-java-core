package org.libprunus.buildguard.rule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.PartitionFacts;
import org.libprunus.buildguard.source.PartitionFacts.Partition;
import org.libprunus.buildguard.table.TableRequirement;

public final class RuleExecution {
    public record Binding(IndexedStaticCheck rule, Set<Partition> partitions, Partition settlement) {
        public Binding {
            partitions = Set.copyOf(partitions);
        }
    }

    public record Inputs(
            String module,
            Map<Partition, CheckContext> partitions,
            Map<FactKey<?>, PartitionFacts<?>> facts,
            Set<TableRequirement> tables,
            Set<String> enabledUpstream,
            Map<String, RuleResult> upstream) {
        public Inputs {
            partitions = Map.copyOf(partitions);
            facts = Map.copyOf(facts);
            tables = Set.copyOf(tables);
            enabledUpstream = Set.copyOf(enabledUpstream);
            upstream = Map.copyOf(upstream);
            if (!enabledUpstream.equals(upstream.keySet())) {
                throw new IllegalArgumentException("Disabled upstream or missing upstream result");
            }
        }
    }

    private record Invocation(IndexedStaticCheck rule, Set<Finding> findings) implements FindingSink {
        @Override
        public void report(Finding finding) {
            if (!rule.id().equals(finding.ruleId())
                    || !rule.declaration()
                            .symbolKinds()
                            .contains(finding.symbol().kind())) {
                throw new IllegalStateException("Finding outside declaration of " + rule.id());
            }
            findings.add(finding);
        }
    }

    private RuleExecution() {}

    public static List<RuleResult> settle(Inputs inputs, List<Binding> enabled) {
        var bindings = new LinkedHashMap<String, Binding>();
        var facts = new HashMap<FactKey<?>, Object>();
        var results = new LinkedHashMap<>(inputs.upstream());
        results.forEach((id, result) -> {
            if (!id.equals(result.ruleId())) {
                throw new IllegalArgumentException("Mismatched upstream result " + id);
            }
        });
        for (var binding : enabled) {
            var rule = binding.rule();
            if (results.containsKey(rule.id()) || bindings.putIfAbsent(rule.id(), binding) != null) {
                throw new IllegalStateException("Duplicate execution binding " + rule.id());
            }
            validate(inputs, binding, facts);
        }
        var order = new ArrayList<Binding>();
        var visited = new HashSet<>(results.keySet());
        var visiting = new HashSet<String>();
        for (var id : bindings.keySet()) {
            order(id, bindings, visiting, visited, order);
        }
        var invocations = new LinkedHashMap<String, Invocation>();
        var subscribers = new java.util.TreeMap<Partition, List<Invocation>>();
        for (var binding : order) {
            var invocation = new Invocation(binding.rule(), new java.util.LinkedHashSet<>());
            invocations.put(binding.rule().id(), invocation);
            if (binding.rule() instanceof ManagedCheck) {
                continue;
            }
            for (var partition : binding.partitions()) {
                subscribers
                        .computeIfAbsent(partition, ignored -> new ArrayList<>())
                        .add(invocation);
            }
        }
        subscribers.forEach((partition, listeners) -> {
            var context = java.util.Objects.requireNonNull(inputs.partitions().get(partition));
            for (var node : context.model().nodes()) {
                for (var listener : listeners) {
                    listener.rule().inspect(node, context, listener);
                }
            }
        });
        var published = new ArrayList<RuleResult>();
        for (var binding : order) {
            var rule = binding.rule();
            var invocation = java.util.Objects.requireNonNull(invocations.get(rule.id()));
            rule.finish(
                    new SettlementContext() {
                        public CheckContext input() {
                            return java.util.Objects.requireNonNull(
                                    inputs.partitions().get(binding.settlement()));
                        }

                        public <T> T fact(FactKey<T> key) {
                            if (!rule.declaration().requiredFacts().contains(key)) {
                                throw new IllegalStateException("Undeclared fact " + key);
                            }
                            return key.valueType().cast(java.util.Objects.requireNonNull(facts.get(key)));
                        }

                        public RuleResult result(String id) {
                            if (!rule.declaration().requiredRuleResults().contains(id)) {
                                throw new IllegalStateException("Undeclared result " + id);
                            }
                            return java.util.Objects.requireNonNull(results.get(id));
                        }
                    },
                    invocation);
            var result = new RuleResult(rule.id(), List.copyOf(invocation.findings()));
            results.put(rule.id(), result);
            published.add(result);
        }
        return List.copyOf(published);
    }

    private static void validate(Inputs inputs, Binding binding, Map<FactKey<?>, Object> values) {
        var declaration = binding.rule().declaration();
        var capabilities = new java.util.EnumMap<org.libprunus.buildguard.source.InputKind, Set<String>>(
                org.libprunus.buildguard.source.InputKind.class);
        for (var partition : binding.partitions()) {
            var context = inputs.partitions().get(partition);
            if (context == null
                    || !inputs.module().equals(context.module())
                    || context.input() != partition.input()
                    || context.model().kind() != context.input()) {
                throw new IllegalStateException("Missing input or capability for " + partition);
            }
            capabilities
                    .computeIfAbsent(context.input(), ignored -> new HashSet<>())
                    .addAll(context.model().capabilities());
        }
        if (binding.partitions().isEmpty()
                || !capabilities.keySet().equals(declaration.inputs())
                || declaration.requiredCapabilities().entrySet().stream()
                        .anyMatch(entry -> !capabilities
                                .getOrDefault(entry.getKey(), Set.of())
                                .containsAll(entry.getValue()))
                || !binding.partitions().contains(binding.settlement())
                || binding.settlement().input() != declaration.settlementInput()
                || !inputs.tables().containsAll(declaration.requiredTables())) {
            throw new IllegalStateException(
                    "Incomplete execution mapping for " + binding.rule().id());
        }
        for (var key : declaration.requiredFacts()) {
            var producer = inputs.facts().get(key);
            if (producer == null
                    || !key.equals(producer.key())
                    || !binding.partitions().containsAll(producer.expected())) {
                throw new IllegalStateException("Missing or mismatched producer for " + key);
            }
            values.computeIfAbsent(key, unused -> producer.complete());
        }
    }

    private static void order(
            String id, Map<String, Binding> bindings, Set<String> visiting, Set<String> visited, List<Binding> order) {
        if (visited.contains(id)) {
            return;
        }
        var binding = bindings.get(id);
        if (binding == null || !visiting.add(id)) {
            throw new IllegalStateException("Missing upstream result, disabled rule or dependency cycle at " + id);
        }
        for (String dependency : binding.rule().declaration().requiredRuleResults().stream()
                .sorted()
                .toList()) {
            order(dependency, bindings, visiting, visited, order);
        }
        visiting.remove(id);
        visited.add(id);
        order.add(binding);
    }
}
