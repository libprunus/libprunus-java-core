package org.libprunus.buildguard.table;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.TaskRole;

public final class ModuleTableBindings {

    public static final String MODULE_FILE = "config/build-guards/module.json";

    private record Partition(InputKind input, SourceSetRole sourceSet, Origin origin, String task) {
        private boolean binds(FactBinding fact) {
            return input == fact.input()
                    && sourceSet == fact.sourceSet()
                    && origin == fact.origin()
                    && (input == InputKind.CLASS_FILES || task.equals(fact.task()));
        }
    }

    public record FactBinding(InputKind input, SourceSetRole sourceSet, Origin origin, String task, String schemaId) {
        public String partitionKey() {
            return sourceSet.name() + "/" + origin.name() + "/" + task;
        }
    }

    private record Module(
            int schemaVersion,
            String module,
            ModuleRole moduleRole,
            List<Partition> partitions,
            List<String> enabledRules,
            Map<String, TaskRole> taskRoles,
            @Nullable Map<String, List<FactBinding>> factBindings,
            @Nullable Map<TableRole, Binding> tableBindings) {}

    public record Binding(
            TableKind kind,
            int schemaVersion,
            @Nullable String file,
            @Nullable String task,
            @Nullable Object inline) {
        public Binding {
            if ((file == null) == (inline == null) || (task != null && (file == null || task.isBlank()))) {
                throw new IllegalArgumentException("Expected one managed file, task output or inline table");
            }
        }

        public <T> T read(Path root, Class<T> type) {
            return file == null
                    ? GuardReportJson.decode(java.util.Objects.requireNonNull(inline), type)
                    : GuardReportJson.read(managed(root, file), type);
        }
    }

    private ModuleTableBindings() {}

    public static Optional<Binding> find(Path root, String moduleKey, TableRequirement required) {
        var module = read(root, moduleKey);
        if (module == null) {
            return Optional.empty();
        }
        var tables = module.tableBindings();
        var binding = tables == null ? null : tables.get(required.role());
        if (binding != null
                && (binding.kind() != required.kind() || binding.schemaVersion() != required.schemaVersion())) {
            throw new IllegalArgumentException("Wrong table schema for " + required.role());
        }
        return Optional.ofNullable(binding);
    }

    public static Map<String, List<FactBinding>> facts(Path root, String moduleKey) {
        var module = read(root, moduleKey);
        if (module == null || module.factBindings() == null) {
            return Map.of();
        }
        var partitions = Set.copyOf(module.partitions());
        var checked = new java.util.LinkedHashMap<String, List<FactBinding>>();
        module.factBindings().forEach((id, rows) -> {
            if (id.isBlank() || rows.isEmpty() || Set.copyOf(rows).size() != rows.size()) {
                throw new IllegalArgumentException("Empty or duplicate fact mapping for " + id);
            }
            for (var row : rows) {
                if (partitions.stream().noneMatch(partition -> partition.binds(row))
                        || !module.taskRoles().containsKey(row.task())
                        || row.schemaId().isBlank()) {
                    throw new IllegalArgumentException("Unmapped production task or partition for " + id);
                }
            }
            checked.put(id, List.copyOf(rows));
        });
        return Map.copyOf(checked);
    }

    private static @Nullable Module read(Path root, String moduleKey) {
        var file = managed(root, MODULE_FILE);
        if (Files.notExists(file)) {
            return null;
        }
        var module = GuardReportJson.read(file, Module.class);
        if (module.schemaVersion() != 1 || !moduleKey.equals(module.module()) || module.moduleRole() == null) {
            throw new IllegalArgumentException("Invalid module binding for " + moduleKey);
        }
        return module;
    }

    public static Path managed(Path directory, String file) {
        var root = directory.toAbsolutePath().normalize();
        var relative = Path.of(file);
        if (file.isBlank()
                || relative.isAbsolute()
                || !relative.equals(relative.normalize())
                || relative.startsWith("..")) {
            throw new IllegalArgumentException("Expected a module-relative table path");
        }
        var target = root.resolve(relative);
        try {
            // Task outputs can be absent during configuration. Check the nearest existing ancestor as well.
            var parent = target;
            while (Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) {
                parent = java.util.Objects.requireNonNull(parent.getParent());
            }
            if (!parent.toRealPath().startsWith(root.toRealPath())) {
                throw new IllegalArgumentException("Table path leaves its module");
            }
            return target;
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot resolve table path", failure);
        }
    }
}
