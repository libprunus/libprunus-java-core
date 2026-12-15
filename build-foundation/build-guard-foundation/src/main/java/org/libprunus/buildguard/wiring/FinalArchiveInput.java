package org.libprunus.buildguard.wiring;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.gradle.api.Project;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.archive.FinalArchiveContents;
import org.libprunus.buildguard.rule.CheckContext;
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

public final class FinalArchiveInput implements ModuleGuardHost.InputAdapter {
    static void install(Project project, ModuleRuleBindings.Manifest manifest, TaskProvider<ModuleGuardHost> host) {
        var directory = project.getLayout().getProjectDirectory().getAsFile().toPath();
        for (var row : bindings(directory, manifest)) {
            var producer = project.getTasks().named(row.task(), AbstractArchiveTask.class);
            var selected = project.getObjects().newInstance(GuardInputFiles.class);
            selected.getFiles().from(producer.flatMap(AbstractArchiveTask::getArchiveFile));
            host.configure(task -> {
                task.getArchiveOutputs().put(row.partitionKey(), selected);
                task.dependsOn(producer);
            });
        }
    }

    private static List<ModuleTableBindings.FactBinding> bindings(
            Path directory, ModuleRuleBindings.Manifest manifest) {
        return ModuleTableBindings.facts(directory, manifest.module())
                .getOrDefault(FinalArchiveContents.KEY.producerId(), List.of())
                .stream()
                .filter(row -> row.input() == FinalArchiveContents.KEY.input()
                        && row.schemaId().equals(FinalArchiveContents.KEY.schemaId()))
                .toList();
    }

    @Override
    public InputKind input() {
        return InputKind.ARCHIVE;
    }

    @Override
    public Set<FactKey<?>> providedFacts() {
        return Set.of(FinalArchiveContents.KEY);
    }

    @Override
    public Map<Partition, Set<String>> inventory(
            Path directory,
            ModuleRuleBindings.Manifest manifest,
            ModuleRuleBindings.Scope scope,
            Map<Partition, Set<String>> taskInventory) {
        var expected = new HashMap<Partition, Set<String>>();
        for (var row : bindings(directory, manifest)) {
            if (scope.sourceSet() == row.sourceSet() && scope.origin() == row.origin()) {
                var partition = new Partition(input(), row.partitionKey());
                expected.put(
                        partition,
                        Objects.requireNonNull(taskInventory.get(partition), "Missing archive task inventory"));
            }
        }
        return expected;
    }

    @Override
    public ModuleGuardHost.Observation read(
            Path directory,
            Path build,
            ModuleRuleBindings.Manifest manifest,
            Partition partition,
            ArchiveFormatViews.Owner archives,
            Set<String> targets) {
        var row = bindings(directory, manifest).stream()
                .filter(binding -> binding.partitionKey().equals(partition.partitionKey()))
                .findFirst()
                .orElseThrow();
        var tables = new ProjectTables() {
            public <T> T require(TableRole role, Class<T> type) {
                return Objects.requireNonNull(
                                Objects.requireNonNull(manifest.tableBindings()).get(role))
                        .read(directory, type);
            }
        };
        var archiveLimits = ModuleTableBindings.find(
                        directory,
                        manifest.module(),
                        new org.libprunus.buildguard.table.TableRequirement(
                                TableRole.THRESHOLDS, org.libprunus.buildguard.table.TableKind.THRESHOLDS, 1))
                .orElseThrow()
                .read(directory, ArchiveLimits.class);
        var files = new HashMap<String, FinalArchiveContents.Artifact>();
        var nodes = new java.util.ArrayList<InputNode>();
        for (var name : new java.util.TreeSet<>(targets)) {
            try {
                var registered = archives.register(
                        ModuleTableBindings.managed(directory, name),
                        row.sourceSet().name(),
                        archiveLimits.maximumArchiveBytes(),
                        archiveLimits.maximumEntries());
                var artifact = FinalArchiveContents.read(registered, archiveLimits.maximumDescriptorBytes());
                files.put(name, artifact);
                artifact.entries().keySet().stream()
                        .sorted()
                        .map(entry -> new ArchiveNode(name + "!/" + entry))
                        .forEach(nodes::add);
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot inspect final archive", failure);
            }
        }
        var index = new FinalArchiveContents(files);
        var model = new NodeListInputView(
                input(), () -> Set.of(FinalArchiveContents.KEY.producerId()), nodes, type -> index);
        var symbols = nodes.stream()
                .map(node -> node.enclosingSymbol().orElseThrow())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        var context = new CheckContext(
                manifest.module(),
                input(),
                Optional.of(row.sourceSet()),
                Optional.empty(),
                model,
                tables,
                (kind, key) -> Optional.of(new Symbol(kind, key)).filter(symbols::contains));
        return new ModuleGuardHost.Observation(context, files.keySet(), Optional.empty(), true);
    }

    private record ArchiveLimits(long maximumArchiveBytes, int maximumEntries, int maximumDescriptorBytes) {
        private ArchiveLimits {
            if (maximumArchiveBytes <= 0 || maximumEntries <= 0 || maximumDescriptorBytes <= 0) {
                throw new IllegalArgumentException("Archive limits must be positive");
            }
        }
    }

    private record ArchiveNode(String key) implements InputNode {
        public String kind() {
            return "archive-entry";
        }

        public Optional<Symbol> enclosingSymbol() {
            return Optional.of(new Symbol(SymbolKind.ARCHIVE_ENTRY, key));
        }

        public Optional<SourcePosition> position() {
            return Optional.empty();
        }
    }

    @Override
    public <T> T merge(FactKey<T> key, List<T> contributions) {
        if (!key.equals(FinalArchiveContents.KEY)) {
            throw new IllegalArgumentException("Unrecognized final archive projection");
        }
        var joined = new HashMap<String, FinalArchiveContents.Artifact>();
        for (var part : contributions) {
            FinalArchiveContents.class.cast(part).files().forEach((name, file) -> {
                if (joined.putIfAbsent(name, file) != null) {
                    throw new IllegalStateException("Ambiguous final archive ownership");
                }
            });
        }
        return key.valueType().cast(new FinalArchiveContents(joined));
    }
}
