package org.libprunus.buildguard.source;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public record CompilerFacts(List<Call> calls, List<Dispatch> dispatches) {
    public static final FactKey<CompilerFacts> JAVA =
            new FactKey<>(InputKind.JAVA_SOURCE, "javac-symbols", "compiler-facts/v1", CompilerFacts.class);
    public static final FactKey<CompilerFacts> GROOVY =
            new FactKey<>(InputKind.TEXT_BUILD, "groovy-symbols", "compiler-facts/v1", CompilerFacts.class);

    public enum ArgumentKind {
        VALUE,
        BARE_NULL
    }

    public record Argument(String type, ArgumentKind kind) {}

    public record Call(String owner, String member, List<Argument> arguments, SourcePosition position) {
        public Call {
            arguments = List.copyOf(arguments);
        }
    }

    public record ClosedType(String type, Set<String> branches) {
        public ClosedType {
            branches = Set.copyOf(branches);
        }
    }

    public record Dispatch(ClosedType type, Set<String> handled, boolean hasDefault, SourcePosition position) {
        public Dispatch {
            handled = Set.copyOf(handled);
        }
    }

    public CompilerFacts {
        calls = List.copyOf(calls);
        dispatches = List.copyOf(dispatches);
    }

    public static CompilerFacts merge(List<CompilerFacts> partitions) {
        var builder = new Builder();
        for (var part : partitions) {
            builder.calls.addAll(part.calls);
            builder.dispatches.addAll(part.dispatches);
        }
        return builder.finish();
    }

    public static final class Builder {
        public final List<Call> calls = new ArrayList<>();
        public final List<Dispatch> dispatches = new ArrayList<>();

        public CompilerFacts finish() {
            return new CompilerFacts(calls, dispatches);
        }
    }
}
