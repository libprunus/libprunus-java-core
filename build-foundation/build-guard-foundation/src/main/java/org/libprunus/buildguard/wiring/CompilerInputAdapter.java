package org.libprunus.buildguard.wiring;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.gradle.api.Project;
import org.gradle.api.tasks.SourceTask;
import org.gradle.api.tasks.TaskProvider;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.javasource.NativeEnumCases;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.rule.RuleResult;
import org.libprunus.buildguard.rule.SourceStructureChecks.TestDeterminism;
import org.libprunus.buildguard.settlement.JvmFactProducers;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.CompilerFragment;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.InputNode;
import org.libprunus.buildguard.source.PartitionFacts.Partition;
import org.libprunus.buildguard.source.SourcePosition;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.ProjectTables;
import org.libprunus.buildguard.table.TableRole;

abstract class CompilerInputAdapter implements ModuleGuardHost.InputAdapter {
    // Missing enum cases are compile errors, so a compilation that completed carries no such finding.
    private static final NativeEnumCases COMPLETED_COMPILE =
            new NativeEnumCases(new RuleResult(NativeEnumCases.ID, List.of()));

    private final FactKey<CompilerFacts> compilerFacts;
    private final String fragmentName;

    CompilerInputAdapter(FactKey<CompilerFacts> compilerFacts, String fragmentName) {
        this.compilerFacts = compilerFacts;
        this.fragmentName = fragmentName;
    }

    static List<File> implementationFiles(Class<?> entry) {
        return List.of(
                        entry,
                        tools.jackson.databind.json.JsonMapper.class,
                        tools.jackson.core.JsonToken.class,
                        com.fasterxml.jackson.annotation.JsonProperty.class)
                .stream()
                .map(type -> {
                    try {
                        return new File(type.getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI());
                    } catch (URISyntaxException failure) {
                        throw new IllegalStateException("Invalid compiler tool location", failure);
                    }
                })
                .distinct()
                .toList();
    }

    static List<ModuleTableBindings.FactBinding> validatedBindings(
            Path directory,
            ModuleRuleBindings.Manifest manifest,
            FactKey<CompilerFacts> compilerFacts,
            String refusal) {
        var rows = ModuleTableBindings.facts(directory, manifest.module())
                .getOrDefault(compilerFacts.producerId(), List.of());
        for (var row : rows) {
            if (row.input() != compilerFacts.input()
                    || !compilerFacts.schemaId().equals(row.schemaId())) {
                throw new IllegalArgumentException(refusal);
            }
        }
        return rows;
    }

    static String fragmentPath(String partitionKey, String fragmentName) {
        return "build-guards/fragments/" + partitionKey + "/" + fragmentName;
    }

    static String taskIdentity(ModuleRuleBindings.Manifest manifest, String task) {
        return (manifest.module().equals(":") ? "" : manifest.module()) + ":" + task;
    }

    @Override
    public InputKind input() {
        return compilerFacts.input();
    }

    @Override
    public Set<FactKey<?>> providedFacts() {
        return Set.of(compilerFacts);
    }

    @Override
    public Map<Partition, Set<String>> inventory(
            Path directory,
            ModuleRuleBindings.Manifest manifest,
            ModuleRuleBindings.Scope scope,
            Map<Partition, Set<String>> taskInventory) {
        var partitions = new TreeMap<Partition, Set<String>>();
        ModuleTableBindings.facts(directory, manifest.module())
                .getOrDefault(compilerFacts.producerId(), List.of())
                .stream()
                .filter(row -> row.input() == scope.input()
                        && row.sourceSet() == scope.sourceSet()
                        && row.origin() == scope.origin())
                .forEach(row -> {
                    var partition = new Partition(row.input(), row.partitionKey());
                    partitions.put(
                            partition,
                            Objects.requireNonNull(taskInventory.get(partition), "Missing compiler inventory"));
                });
        return partitions;
    }

    @Override
    public ModuleGuardHost.Observation read(
            Path directory,
            Path build,
            ModuleRuleBindings.Manifest manifest,
            Partition partition,
            ArchiveFormatViews.Owner archives,
            Set<String> targets) {
        var row = binding(directory, manifest, partition);
        var fragment = GuardReportJson.read(
                ModuleTableBindings.managed(build, fragmentPath(row.partitionKey(), fragmentName)),
                CompilerFragment.class);
        String expectedTask = taskIdentity(manifest, row.task());
        if (!expectedTask.equals(fragment.task()) || !compilerFacts.schemaId().equals(fragment.schema())) {
            throw new IllegalStateException("Mismatched compiler fragment for " + expectedTask);
        }
        if (fragment.sources().isEmpty()) {
            throw new IllegalStateException("Unverified empty compiler fragment for " + expectedTask);
        }
        return observation(directory, manifest, row, new TreeMap<>(fragment.sources()));
    }

    final void prepare(
            Project project, TaskProvider<? extends SourceTask> compiler, ModuleTableBindings.FactBinding row) {
        var build = project.getLayout().getBuildDirectory();
        var relative = fragmentPath(row.partitionKey(), fragmentName);
        compiler.configure(task -> task.doFirst(ignored -> {
            var path = ModuleTableBindings.managed(build.get().getAsFile().toPath(), relative);
            try {
                Files.deleteIfExists(path);
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot invalidate compiler fragment", failure);
            }
        }));
    }

    final ModuleGuardHost.Observation readEmpty(
            Path directory, Path build, ModuleRuleBindings.Manifest manifest, Partition partition) {
        var row = binding(directory, manifest, partition);
        var file = ModuleTableBindings.managed(build, fragmentPath(row.partitionKey(), fragmentName));
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Unresolved or stale compiler fragment for " + partition);
        }
        return observation(directory, manifest, row, Map.of());
    }

    private ModuleTableBindings.FactBinding binding(
            Path directory, ModuleRuleBindings.Manifest manifest, Partition partition) {
        return ModuleTableBindings.facts(directory, manifest.module())
                .getOrDefault(compilerFacts.producerId(), List.of())
                .stream()
                .filter(binding -> binding.partitionKey().equals(partition.partitionKey()))
                .findFirst()
                .orElseThrow();
    }

    private ModuleGuardHost.Observation observation(
            Path directory,
            ModuleRuleBindings.Manifest manifest,
            ModuleTableBindings.FactBinding row,
            Map<String, CompilerFacts> sources) {
        var nodes = sources.keySet().stream().map(Source::new).toList();
        var facts = CompilerFacts.merge(List.copyOf(sources.values()));
        var model = new NodeListInputView(
                input(),
                () -> Set.of(compilerFacts.producerId()),
                nodes,
                type -> type == NativeEnumCases.class && !sources.isEmpty() ? COMPLETED_COMPILE : facts);
        ProjectTables tables = new ProjectTables() {
            public <T> T require(TableRole role, Class<T> type) {
                return Objects.requireNonNull(
                                Objects.requireNonNull(manifest.tableBindings()).get(role))
                        .read(directory, type);
            }
        };
        var context = new CheckContext(
                manifest.module(),
                input(),
                Optional.of(row.sourceSet()),
                Optional.empty(),
                model,
                tables,
                (kind, key) -> kind == SymbolKind.PATH && sources.containsKey(key)
                        ? Optional.of(new Symbol(kind, key))
                        : Optional.empty());
        return new ModuleGuardHost.Observation(
                context,
                sources.keySet(),
                sources.isEmpty() ? Optional.of(TestDeterminism.NO_SOURCES) : Optional.empty(),
                true);
    }

    @Override
    public <T> T merge(FactKey<T> key, List<T> contributions) {
        var type = key.valueType();
        if (type == CompilerFacts.class) {
            return type.cast(CompilerFacts.merge(
                    contributions.stream().map(CompilerFacts.class::cast).toList()));
        }
        if (type == JvmFactProducers.Calls.class) {
            return type.cast(new JvmFactProducers.Calls(contributions.stream()
                    .map(JvmFactProducers.Calls.class::cast)
                    .flatMap(row -> row.calls().stream())
                    .toList()));
        }
        throw new IllegalArgumentException("Unsupported compiler projection " + key);
    }

    private record Source(String path) implements InputNode {
        public String kind() {
            return "source";
        }

        public Optional<Symbol> enclosingSymbol() {
            return Optional.of(new Symbol(SymbolKind.PATH, path));
        }

        public Optional<SourcePosition> position() {
            return Optional.empty();
        }
    }
}
