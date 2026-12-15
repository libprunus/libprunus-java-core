package org.libprunus.buildguard.settlement;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.libprunus.buildguard.javasource.NativeEnumCases;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;

public final class JvmFactProducers {
    public record Producer<T>(FactKey<T> key, Function<CheckContext, T> project) {
        public T read(CheckContext context) {
            if (context.input() != key.input() || context.model().kind() != key.input()) {
                throw new IllegalArgumentException("Wrong partition for " + key);
            }
            return key.valueType().cast(java.util.Objects.requireNonNull(project.apply(context)));
        }
    }

    public record Calls(List<CompilerFacts.Call> calls) {}

    private static final List<Producer<?>> PRODUCERS = List.of(
            view(CompilerFacts.JAVA),
            view(CompilerFacts.GROOVY),
            compiler(
                    InputKind.JAVA_SOURCE,
                    "positional-count",
                    Calls.class,
                    facts -> calls(facts, call -> call.arguments().size() > 4)),
            compiler(
                    InputKind.JAVA_SOURCE,
                    "positional-adjacent-type",
                    Calls.class,
                    facts -> calls(facts, JvmFactProducers::adjacent)),
            compiler(
                    InputKind.JAVA_SOURCE,
                    "positional-null",
                    Calls.class,
                    facts -> calls(
                            facts,
                            call -> call.arguments().stream()
                                    .anyMatch(argument -> argument.kind() == CompilerFacts.ArgumentKind.BARE_NULL))),
            compiler(InputKind.JAVA_SOURCE, "test-determinism", Calls.class, JvmFactProducers::directTimingCalls),
            compiler(InputKind.TEXT_BUILD, "test-determinism", Calls.class, JvmFactProducers::directTimingCalls),
            producer(
                    InputKind.JAVA_SOURCE,
                    NativeEnumCases.ID,
                    NativeEnumCases.class,
                    context -> context.model().view(NativeEnumCases.class)));

    private static final Map<FactKey<?>, Producer<?>> BY_KEY = PRODUCERS.stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Producer::key, Function.identity()));

    private JvmFactProducers() {}

    public static Map<FactKey<?>, Producer<?>> registered() {
        return BY_KEY;
    }

    private static Calls calls(CompilerFacts facts, java.util.function.Predicate<CompilerFacts.Call> predicate) {
        return new Calls(facts.calls().stream().filter(predicate).toList());
    }

    private static Calls directTimingCalls(CompilerFacts facts) {
        return calls(facts, call -> {
            int parameters = call.member().indexOf('(');
            String method = parameters < 0 ? call.member() : call.member().substring(0, parameters);
            return switch (call.owner()) {
                case "java.lang.Thread" -> method.equals("sleep");
                case "java.lang.System" -> method.equals("currentTimeMillis") || method.equals("nanoTime");
                case "java.lang.management.ThreadMXBean", "com.sun.management.ThreadMXBean" ->
                    switch (method) {
                        case "getCurrentThreadCpuTime",
                                "getCurrentThreadUserTime",
                                "getThreadCpuTime",
                                "getThreadUserTime" -> true;
                        default -> false;
                    };
                case "java.time.Instant",
                        "java.time.LocalDate",
                        "java.time.LocalDateTime",
                        "java.time.LocalTime",
                        "java.time.ZonedDateTime",
                        "java.time.OffsetTime",
                        "java.time.OffsetDateTime",
                        "java.time.Year",
                        "java.time.YearMonth",
                        "java.time.MonthDay" ->
                    method.equals("now")
                            && (call.arguments().isEmpty()
                                    || call.member().endsWith("(java.time.ZoneId)")
                                    || call.arguments().stream()
                                            .anyMatch(
                                                    argument -> argument.type().equals("java.time.ZoneId")));
                default -> false;
            };
        });
    }

    private static boolean adjacent(CompilerFacts.Call call) {
        var arguments = call.arguments();
        for (int index = 1; index < arguments.size(); index++) {
            if (arguments.get(index - 1).type().equals(arguments.get(index).type())) {
                return true;
            }
        }
        return false;
    }

    private static <T> Producer<T> view(FactKey<T> key) {
        return new Producer<>(key, context -> context.model().view(key.valueType()));
    }

    private static <T> Producer<T> compiler(
            InputKind input, String id, Class<T> type, Function<CompilerFacts, T> project) {
        return producer(
                input, id, type, context -> project.apply(context.model().view(CompilerFacts.class)));
    }

    private static <T> Producer<T> producer(
            InputKind input, String id, Class<T> type, Function<CheckContext, T> project) {
        return new Producer<>(new FactKey<>(input, id, id + "/v1", type), project);
    }
}
