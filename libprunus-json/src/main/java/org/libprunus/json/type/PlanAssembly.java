package org.libprunus.json.type;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonObject;
import org.libprunus.json.type.TypePlan.Budget;
import org.libprunus.json.type.TypePlan.BuildResult;
import org.libprunus.json.type.TypePlan.Built;
import org.libprunus.json.type.TypePlan.Issue;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Problems;
import org.libprunus.json.type.TypePlan.RegisteredDomain;
import org.libprunus.json.type.TypePlan.Rejected;
import org.libprunus.json.type.TypePlan.Rule;

final class PlanAssembly {
    record Settings(Map<String, RegisteredDomain> domains, Budget budget, Optional<String> measuredField) {
        Settings {
            domains = Map.copyOf(domains);
        }

        @Override
        public String toString() {
            return "Settings";
        }
    }

    private final JsonObject specification;
    private final Map<String, RegisteredDomain> domains = new LinkedHashMap<>();
    private final List<Issue> issues = new ArrayList<>();
    private Budget budget = Budget.defaults();
    private Map<String, Long> parameters = Map.of();
    private Optional<String> measuredField = Optional.empty();
    private static final VarHandle CACHE;

    static {
        try {
            CACHE = MethodHandles.lookup().findVarHandle(PlanAssembly.class, "cached", BuildResult.class);
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private @Nullable BuildResult cached;

    PlanAssembly(JsonObject specification) {
        this.specification = specification;
    }

    Settings settings() {
        return new Settings(domains, budget, measuredField);
    }

    void budget(Budget budget) {
        this.budget = budget;
        CACHE.setRelease(this, (BuildResult) null);
    }

    void parameters(Map<String, Long> values) {
        parameters = Map.copyOf(values);
        CACHE.setRelease(this, (BuildResult) null);
    }

    void measure(String name) {
        measuredField = Optional.of(name);
        CACHE.setRelease(this, (BuildResult) null);
    }

    void register(String name, RegisteredDomain domain) {
        if (domains.putIfAbsent(name, domain) != null) issues.add(Issue.at(Rule.REGISTRATION, Pointer.root()));
        CACHE.setRelease(this, (BuildResult) null);
    }

    @Nullable
    BuildResult current() {
        return (BuildResult) CACHE.getAcquire(this);
    }

    BuildResult compile() {
        var current = cached;
        if (current != null) return current;
        if (!issues.isEmpty()) return new Rejected(Problems.of(issues));
        var result = PlanCompiler.compile(this, specification, parameters, budget);
        if (result instanceof Built) CACHE.setRelease(this, result);
        return result;
    }
}
