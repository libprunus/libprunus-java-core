package org.libprunus.buildguard.source;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public record PartitionFacts<T>(
        FactKey<T> key, Set<Partition> expected, Map<Partition, T> contributions, Function<List<T>, T> merge) {
    public record Partition(InputKind input, String partitionKey) implements Comparable<Partition> {
        @Override
        public int compareTo(Partition other) {
            int kind = input.compareTo(other.input);
            return kind == 0 ? partitionKey.compareTo(other.partitionKey) : kind;
        }
    }

    public PartitionFacts {
        expected = Set.copyOf(expected);
        contributions = Map.copyOf(contributions);
    }

    public T complete() {
        if (expected.isEmpty() || contributions.size() != expected.size() || !expected.equals(contributions.keySet())) {
            throw new IllegalStateException("Incomplete partition mapping for " + key + ": expected " + expected
                    + ", received " + contributions.keySet());
        }
        var values = expected.stream()
                .sorted()
                .map(partition -> {
                    if (partition.input() != key.input()) {
                        throw new IllegalStateException("Wrong input for " + partition);
                    }
                    return key.valueType().cast(contributions.get(partition));
                })
                .toList();
        return key.valueType().cast(java.util.Objects.requireNonNull(merge.apply(values)));
    }
}
