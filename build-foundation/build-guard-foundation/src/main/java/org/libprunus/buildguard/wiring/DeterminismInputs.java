package org.libprunus.buildguard.wiring;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.FileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.GroovySourceDirectorySet;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.SourceTask;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.GroovyCompile;
import org.gradle.api.tasks.compile.JavaCompile;
import org.libprunus.buildguard.rule.IndexedStaticCheck;
import org.libprunus.buildguard.rule.SourceStructureChecks.TestDeterminism;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.PartitionFacts.Partition;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.ModuleTableBindings.FactBinding;
import org.libprunus.buildguard.wiring.ModuleRuleBindings.Manifest;
import org.libprunus.buildguard.wiring.ModuleRuleBindings.Scope;

public abstract class DeterminismInputs {
    public enum Outcome {
        NO_SOURCE,
        CLEANED,
        EXECUTED,
        REUSED
    }

    @Input
    public abstract Property<String> getTaskPath();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getDeclaredSources();

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getCompileSources();

    @Internal
    public abstract Property<Outcome> getOutcome();

    static void install(Project project, Manifest manifest, TaskProvider<ModuleGuardHost> host) {
        var sets = project.getExtensions().getByType(SourceSetContainer.class);
        var bindings = ModuleTableBindings.facts(project.getProjectDir().toPath(), manifest.module());
        var determinismBindings = bindings.getOrDefault(TestDeterminism.ID, List.of());
        var expected = new HashSet<FactBinding>();
        for (var set : sets) {
            var role = switch (set.getName()) {
                case SourceSet.TEST_SOURCE_SET_NAME -> SourceSetRole.TEST;
                case "integrationTest" -> SourceSetRole.INTEGRATION_TEST;
                case "testFixtures" -> SourceSetRole.TEST_FIXTURES;
                default -> null;
            };
            if (role == null) {
                continue;
            }
            var origin = role == SourceSetRole.TEST_FIXTURES ? Origin.FIXTURE : Origin.TEST;
            var groovy = set.getExtensions().findByType(GroovySourceDirectorySet.class);
            for (var key : List.of(CompilerFacts.JAVA, CompilerFacts.GROOVY)) {
                boolean java = key == CompilerFacts.JAVA;
                String name = java ? set.getCompileJavaTaskName() : set.getCompileTaskName("groovy");
                var projection = new FactBinding(key.input(), role, origin, name, TestDeterminism.ID + "/v1");
                if (role == SourceSetRole.TEST_FIXTURES && !determinismBindings.contains(projection)) {
                    continue;
                }
                if (!expected.add(projection)
                        || manifest.taskRoles().get(name) != (java ? TaskRole.COMPILE : TaskRole.GROOVY_COMPILE)
                        || !bindings.getOrDefault(key.producerId(), List.of())
                                .contains(new FactBinding(key.input(), role, origin, name, key.schemaId()))) {
                    throw new IllegalStateException("Incomplete compiler binding " + projection);
                }
                TaskProvider<? extends SourceTask> compiler = java
                        ? project.getTasks().named(name, JavaCompile.class)
                        : project.getTasks().named(name, GroovyCompile.class);
                CompilerInputAdapter adapter = java ? new JavaCompilerInputAdapter() : new GroovyCompilerInputAdapter();
                adapter.prepare(project, compiler, projection);
                var files = project.getObjects().newInstance(DeterminismInputs.class);
                files.getDeclaredSources().from(java ? set.getJava() : Objects.requireNonNull(groovy));
                files.getCompileSources().from(compiler.map(SourceTask::getSource));
                files.getTaskPath().set(compiler.map(Task::getPath));
                files.getOutcome().set(compiler.map(DeterminismInputs::outcome));
                host.configure(task -> task.getDeterminismInputs().put(projection.partitionKey(), files));
            }
        }
        if (expected.isEmpty() || !expected.equals(Set.copyOf(determinismBindings))) {
            throw new IllegalStateException("Incomplete test compiler projections in " + manifest.module());
        }
    }

    private static Outcome outcome(Task task) {
        var state = task.getState();
        if (!state.getExecuted() || state.getFailure() != null) {
            throw new IllegalStateException("Unfinished compiler " + task.getPath());
        }
        if (state.getNoSource()) {
            return Outcome.NO_SOURCE;
        }
        if (state.getUpToDate()) {
            return Outcome.REUSED;
        }
        if (state.getSkipped()) {
            throw new IllegalStateException("Skipped compiler " + task.getPath());
        }
        // Gradle records removal of previous outputs on empty primary inputs as execution without an action.
        return state.getDidWork() ? Outcome.EXECUTED : Outcome.CLEANED;
    }

    private static Set<String> targets(Path directory, FileCollection files) {
        return files.getFiles().stream()
                .map(file -> directory.relativize(file.toPath()).toString().replace(java.io.File.separatorChar, '/'))
                .collect(Collectors.toUnmodifiableSet());
    }

    record Proof(String task, Outcome outcome, List<String> expected) {}

    record Receipt(Partition partition, Proof compiler, List<String> observed, String condition) {}

    static final class Coverage {
        private final Map<Partition, Proof> proofs = new HashMap<>();
        private final Map<Partition, Receipt> receipts = new TreeMap<>();

        boolean applies(IndexedStaticCheck rule, Scope scope) {
            var declaration = rule.declaration();
            return declaration.inputs().contains(scope.input())
                    && declaration.scope().sourceSets().contains(scope.sourceSet())
                    && declaration.scope().origins().contains(scope.origin())
                    && (!(rule instanceof TestDeterminism)
                            || scope.sourceSet() != SourceSetRole.TEST_FIXTURES
                            || proofs.containsKey(new Partition(
                                    scope.input(), scope.sourceSet() + "/" + scope.origin() + "/" + scope.task())));
        }

        boolean empty(Partition partition) {
            var proof = proofs.get(partition);
            return proof != null && proof.expected().isEmpty();
        }

        void record(Partition partition, ModuleGuardHost.InputAdapter owner, ModuleGuardHost.Observation observed) {
            var proof = proofs.get(partition);
            if (proof == null) {
                return;
            }
            if (!(owner instanceof CompilerInputAdapter)
                    || !observed.targets().equals(Set.copyOf(proof.expected()))
                    || !observed.settlement()) {
                throw new IllegalStateException("Unverified test compiler " + partition);
            }
            receipts.put(
                    partition,
                    new Receipt(
                            partition,
                            proof,
                            observed.targets().stream().sorted().toList(),
                            observed.emptyCondition().orElse("")));
        }

        List<Receipt> complete() {
            if (proofs.isEmpty() || !proofs.keySet().equals(receipts.keySet())) {
                throw new IllegalStateException("Incomplete determinism receipts");
            }
            return List.copyOf(receipts.values());
        }
    }

    static Coverage verify(
            Path directory,
            Manifest manifest,
            Map<String, DeterminismInputs> inputs,
            Map<Partition, Set<String>> inventory) {
        var coverage = new Coverage();
        var bindings = ModuleTableBindings.facts(directory, manifest.module());
        var determinismBindings = bindings.getOrDefault(TestDeterminism.ID, List.of());
        for (var row : determinismBindings) {
            var files = Objects.requireNonNull(inputs.get(row.partitionKey()), "Missing test compiler");
            var task = files.getTaskPath().get();
            var partition = new Partition(row.input(), row.partitionKey());
            var declared = targets(directory, files.getDeclaredSources());
            var actual = targets(directory, files.getCompileSources());
            var outcome = files.getOutcome().get();
            boolean empty = outcome == Outcome.NO_SOURCE || outcome == Outcome.CLEANED;
            if (!task.equals(CompilerInputAdapter.taskIdentity(manifest, row.task()))
                    || !actual.containsAll(declared)
                    || !actual.equals(inventory.get(partition))
                    || empty != actual.isEmpty()
                    || coverage.proofs.putIfAbsent(
                                    partition,
                                    new Proof(
                                            task,
                                            outcome,
                                            actual.stream().sorted().toList()))
                            != null) {
                throw new IllegalStateException("Incomplete test compiler evidence " + partition);
            }
        }
        if (inputs.isEmpty() || inputs.size() != coverage.proofs.size()) {
            throw new IllegalStateException("Missing test compiler in " + manifest.module());
        }
        return coverage;
    }
}
