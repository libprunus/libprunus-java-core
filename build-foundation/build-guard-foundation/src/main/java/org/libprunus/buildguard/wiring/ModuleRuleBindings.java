package org.libprunus.buildguard.wiring;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.rule.CheckDeclaration;
import org.libprunus.buildguard.rule.IndexedStaticCheck;
import org.libprunus.buildguard.rule.StaticCheck;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleRole;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.TableRole;

public final class ModuleRuleBindings {
    public record Scope(InputKind input, SourceSetRole sourceSet, Origin origin, String task) {
        public Scope {
            if (task.isBlank()) {
                throw new IllegalArgumentException("Missing partition producer");
            }
        }
    }

    public record Manifest(
            int schemaVersion,
            String module,
            ModuleRole moduleRole,
            List<Scope> partitions,
            @Nullable List<String> enabledRules,
            Map<String, TaskRole> taskRoles,
            @Nullable Map<String, List<ModuleTableBindings.FactBinding>> factBindings,
            @Nullable Map<TableRole, ModuleTableBindings.Binding> tableBindings) {
        public Manifest {
            if (schemaVersion != 1 || module.isBlank() || moduleRole == null) {
                throw new IllegalArgumentException("Invalid guard module declaration");
            }
            partitions = List.copyOf(partitions);
            enabledRules = enabledRules == null ? List.of() : List.copyOf(enabledRules);
            if (partitions.size() != Set.copyOf(partitions).size()
                    || enabledRules.size() != Set.copyOf(enabledRules).size()
                    || enabledRules.stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException("Duplicate partition or invalid rule selection for " + module);
            }
            taskRoles = Map.copyOf(taskRoles);
        }

        public static Manifest read(Path directory, String module) {
            var file = ModuleTableBindings.managed(directory, ModuleTableBindings.MODULE_FILE);
            var manifest = GuardReportJson.read(file, Manifest.class);
            if (!module.equals(manifest.module())) {
                throw new IllegalArgumentException("Wrong guard module " + manifest.module());
            }
            return manifest;
        }

        public List<String> selection() {
            return java.util.Objects.requireNonNull(enabledRules);
        }
    }

    private final Map<String, IndexedStaticCheck> selected;

    public ModuleRuleBindings(List<String> enabled, ClassLoader loader) {
        if (enabled.isEmpty()) {
            selected = Map.of();
            return;
        }
        var discovered = new LinkedHashMap<String, StaticCheck>();
        for (var check : ServiceLoader.load(StaticCheck.class, loader)) {
            if (check.id().isBlank() || discovered.putIfAbsent(check.id(), check) != null) {
                throw new IllegalStateException("Invalid or duplicate guard declaration " + check.id());
            }
        }
        var bindings = new LinkedHashMap<String, IndexedStaticCheck>();
        for (var id : enabled) {
            if (!(discovered.get(id) instanceof IndexedStaticCheck rule) || bindings.putIfAbsent(id, rule) != null) {
                throw new IllegalStateException("Unknown, duplicate or unbound guard " + id);
            }
        }
        selected = java.util.Collections.unmodifiableMap(bindings);
    }

    static boolean needsInput(List<String> enabled, InputKind input) {
        return needs(enabled, declaration -> declaration.inputs().contains(input));
    }

    static boolean needsTaskRole(List<String> enabled, TaskRole role) {
        return needs(enabled, declaration -> declaration.taskRoles().contains(role));
    }

    private static boolean needs(List<String> enabled, Predicate<CheckDeclaration> declared) {
        var unresolved = new java.util.HashSet<>(enabled);
        for (var check : ServiceLoader.load(StaticCheck.class, ModuleRuleBindings.class.getClassLoader())) {
            if (unresolved.remove(check.id()) && declared.test(check.declaration())) {
                return true;
            }
        }
        return !unresolved.isEmpty();
    }

    public Map<String, IndexedStaticCheck> selected() {
        return selected;
    }
}
