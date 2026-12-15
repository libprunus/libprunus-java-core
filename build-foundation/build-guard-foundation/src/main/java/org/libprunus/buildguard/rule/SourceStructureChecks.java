package org.libprunus.buildguard.rule;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.libprunus.buildguard.settlement.JvmFactProducers;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;

public final class SourceStructureChecks {
    private SourceStructureChecks() {}

    private abstract static class CallCheck extends ManagedCheck {
        CallCheck(String id, RuleScope scope, Set<InputKind> inputs) {
            super(
                    id,
                    new CheckDeclaration(
                            inputs,
                            InputKind.JAVA_SOURCE,
                            scope,
                            Set.of(SymbolKind.PATH),
                            inputs.contains(InputKind.TEXT_BUILD)
                                    ? Set.of(TaskRole.COMPILE, TaskRole.GROOVY_COMPILE)
                                    : Set.of(TaskRole.COMPILE),
                            Set.of(),
                            Map.of(),
                            TestDeterminism.ID.equals(id) ? TestDeterminism.EMPTY : Set.of(),
                            callFacts(id, inputs),
                            Set.of(),
                            Set.of()));
        }

        private static Set<FactKey<?>> callFacts(String id, Set<InputKind> inputs) {
            var keys = JvmFactProducers.registered().keySet().stream()
                    .filter(key -> key.producerId().equals(id)
                            && key.valueType() == JvmFactProducers.Calls.class
                            && inputs.contains(key.input()))
                    .collect(Collectors.toUnmodifiableSet());
            if (keys.size() != inputs.size()) {
                throw new IllegalStateException("Missing attributed call projection");
            }
            return keys;
        }

        @Override
        public final void finish(SettlementContext context, FindingSink sink) {
            for (var key : declaration().requiredFacts()) {
                var evidence = JvmFactProducers.Calls.class.cast(context.fact(key));
                for (var call : evidence.calls()) {
                    sink.report(new Finding(
                            id(),
                            StaticCheckSeverity.ERROR,
                            new Symbol(SymbolKind.PATH, call.position().relativePath()),
                            new OccurrenceKind(id()),
                            Optional.of(call.position()),
                            "Call violates the declared construction or test contract."));
                }
            }
        }
    }

    public static final class PositionalCount extends CallCheck {
        public PositionalCount() {
            super("positional-count", ALL_VARIANTS, Set.of(InputKind.JAVA_SOURCE));
        }
    }

    public static final class AdjacentType extends CallCheck {
        public AdjacentType() {
            super("positional-adjacent-type", ALL_VARIANTS, Set.of(InputKind.JAVA_SOURCE));
        }
    }

    public static final class BareNull extends CallCheck {
        public BareNull() {
            super("positional-null", ALL_VARIANTS, Set.of(InputKind.JAVA_SOURCE));
        }
    }

    public static final class TestDeterminism extends CallCheck {
        public static final String ID = "test-determinism";
        public static final String NO_SOURCES = "no-sources";
        private static final Set<EmptyInput> EMPTY = Set.of(
                new EmptyInput(InputKind.JAVA_SOURCE, "TEST/TEST/compileTestJava", NO_SOURCES),
                new EmptyInput(InputKind.TEXT_BUILD, "TEST/TEST/compileTestGroovy", NO_SOURCES),
                new EmptyInput(InputKind.JAVA_SOURCE, "INTEGRATION_TEST/TEST/compileIntegrationTestJava", NO_SOURCES),
                new EmptyInput(InputKind.TEXT_BUILD, "INTEGRATION_TEST/TEST/compileIntegrationTestGroovy", NO_SOURCES));

        public TestDeterminism() {
            super(
                    ID,
                    new RuleScope(
                            ALL_VARIANTS.moduleRoles(),
                            Set.of(SourceSetRole.TEST, SourceSetRole.TEST_FIXTURES, SourceSetRole.INTEGRATION_TEST),
                            Set.of(Origin.TEST, Origin.FIXTURE)),
                    Set.of(InputKind.JAVA_SOURCE, InputKind.TEXT_BUILD));
        }
    }
}
