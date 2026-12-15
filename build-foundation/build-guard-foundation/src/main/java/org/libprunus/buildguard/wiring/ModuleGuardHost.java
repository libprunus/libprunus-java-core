package org.libprunus.buildguard.wiring;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Predicate;
import org.gradle.api.DefaultTask;
import org.gradle.api.Project;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.report.PublicationSettlement;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.rule.EmptyInput;
import org.libprunus.buildguard.rule.RuleExecution;
import org.libprunus.buildguard.rule.RuleResult;
import org.libprunus.buildguard.rule.SourceStructureChecks.TestDeterminism;
import org.libprunus.buildguard.rule.StaticCheckSeverity;
import org.libprunus.buildguard.settlement.ModuleFactInputs;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.PartitionFacts;
import org.libprunus.buildguard.source.PartitionFacts.Partition;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.TableRequirement;
import org.libprunus.buildguard.wiring.ModuleRuleBindings.Manifest;
import org.libprunus.buildguard.wiring.ModuleRuleBindings.Scope;

@DisableCachingByDefault(because = "Settlement validates the current producer receipts")
public abstract class ModuleGuardHost extends DefaultTask {
    public interface InputAdapter {
        InputKind input();

        Set<FactKey<?>> providedFacts();

        Map<Partition, Set<String>> inventory(
                Path directory, Manifest manifest, Scope scope, Map<Partition, Set<String>> taskInventory);

        Observation read(
                Path directory,
                Path build,
                Manifest manifest,
                Partition partition,
                ArchiveFormatViews.Owner archives,
                Set<String> targets);

        <T> T merge(FactKey<T> key, List<T> contributions);
    }

    public record Observation(
            CheckContext context, Set<String> targets, Optional<String> emptyCondition, boolean settlement) {
        public Observation {
            targets = Set.copyOf(targets);
        }
    }

    public static void install(Project project, Predicate<String> permitted) {
        var directory = project.getLayout().getProjectDirectory();
        if (!Files.exists(
                directory.file(ModuleTableBindings.MODULE_FILE).getAsFile().toPath())) {
            return;
        }
        var manifest = Manifest.read(directory.getAsFile().toPath(), project.getPath());
        var enabled = manifest.selection().stream().filter(permitted).toList();
        if (enabled.isEmpty()) {
            return;
        }
        var tools = project.getConfigurations().maybeCreate("buildGuardRules");
        tools.setCanBeConsumed(false);
        tools.setCanBeResolved(true);
        var tasks = project.getTasks();
        var archives = ArchiveFormatViews.owner(project);
        var settle = tasks.register("settleBuildGuardRules", ModuleGuardHost.class, task -> {
            task.setGroup("verification");
            task.getArchiveOwner().set(archives);
            task.usesService(archives);
            task.getModuleDirectory().set(directory);
            task.getModuleBuildDirectory().set(project.getLayout().getBuildDirectory());
            task.getModuleKey().set(manifest.module());
            task.getEnabledRules().set(enabled);
            if (enabled.contains(TestDeterminism.ID)) {
                task.getDeterminismManifest().set(GuardReportJson.fingerprint(manifest));
                task.getDeterminismReport()
                        .set(project.getLayout()
                                .getBuildDirectory()
                                .file("build-guards/settlement/test-determinism.json"));
            }
            task.getOutputs().upToDateWhen(ignored -> false);
            task.getRuleClasspath().from(tools);
            task.getDispatchReport()
                    .set(project.getLayout().getBuildDirectory().file("build-guards/settlement/module.json"));
            task.dependsOn(tasks.named(
                    Set.of("guardClassFiles", "guardJavaSource", "guardTextBuild", "guardArchive")::contains));
            manifest.taskRoles().forEach((name, role) -> {
                if (role == TaskRole.GUARD_INPUT) {
                    task.dependsOn(name);
                }
            });
        });
        if (enabled.contains(TestDeterminism.ID)) {
            project.getGradle().projectsEvaluated(ignored -> DeterminismInputs.install(project, manifest, settle));
        }
        if (enabled.stream().anyMatch(PublicationSettlement.RULES::contains)) {
            project.getGradle().projectsEvaluated(ignored -> PublicationInputs.install(project, enabled, settle));
        }
        if (ModuleRuleBindings.needsInput(enabled, InputKind.JAVA_SOURCE)) {
            JavaCompilerInputAdapter.install(project, manifest, settle);
        }
        if (ModuleRuleBindings.needsTaskRole(enabled, TaskRole.GROOVY_COMPILE)) {
            GroovyCompilerInputAdapter.install(project, manifest, settle);
        }
        if (ModuleRuleBindings.needsInput(enabled, InputKind.CLASS_FILES)) {
            PreWeaveClassInput.install(project, manifest, settle);
        }
        if (ModuleRuleBindings.needsInput(enabled, InputKind.ARCHIVE)) {
            FinalArchiveInput.install(project, manifest, settle);
        }
        var verify = tasks.register("verifyBuildGuards", task -> {
            task.setGroup("verification");
            task.dependsOn(settle);
        });
        tasks.named(Set.of("check", "build")::contains).configureEach(task -> task.dependsOn(verify));
    }

    @Internal
    public abstract Property<ArchiveFormatViews.Owner> getArchiveOwner();

    @org.gradle.api.tasks.Nested
    public abstract org.gradle.api.provider.MapProperty<String, GuardInputFiles> getCompilerSources();

    @org.gradle.api.tasks.Nested
    public abstract org.gradle.api.provider.MapProperty<String, GuardInputFiles> getGroovySources();

    @org.gradle.api.tasks.Nested
    public abstract org.gradle.api.provider.MapProperty<String, GuardInputFiles> getClassDirectories();

    @org.gradle.api.tasks.Nested
    public abstract org.gradle.api.provider.MapProperty<String, GuardInputFiles> getArchiveOutputs();

    @Classpath
    public abstract ConfigurableFileCollection getRuleClasspath();

    @Internal
    public abstract DirectoryProperty getModuleDirectory();

    @Internal
    public abstract DirectoryProperty getModuleBuildDirectory();

    @Input
    public abstract Property<String> getModuleKey();

    @Input
    public abstract ListProperty<String> getEnabledRules();

    @org.gradle.api.tasks.Optional
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getPublicationReceipt();

    @Internal
    public abstract Property<String> getDeterminismManifest();

    @org.gradle.api.tasks.Nested
    public abstract org.gradle.api.provider.MapProperty<String, DeterminismInputs> getDeterminismInputs();

    @org.gradle.api.tasks.Optional
    @OutputFile
    public abstract RegularFileProperty getDeterminismReport();

    @OutputFile
    public abstract RegularFileProperty getDispatchReport();

    @TaskAction
    public void verify() throws IOException {
        Files.deleteIfExists(getDispatchReport().get().getAsFile().toPath());
        var directory = getModuleDirectory().get().getAsFile().toPath();
        var manifest = Manifest.read(directory, getModuleKey().get());
        var urls = new ArrayList<URL>();
        for (var file : getRuleClasspath()) {
            urls.add(file.toURI().toURL());
        }
        try (var loader = new URLClassLoader(urls.toArray(URL[]::new), ModuleGuardHost.class.getClassLoader())) {
            verify(directory, manifest, loader);
        }
    }

    private void verify(Path directory, Manifest manifest, ClassLoader loader) {
        var enabled = getEnabledRules().get();
        var measured = new ArrayList<RuleResult>();
        if (getPublicationReceipt().isPresent()) {
            var receipt = GuardReportJson.read(
                    getPublicationReceipt().get().getAsFile().toPath(), PublicationSettlement.class);
            var selected = enabled.stream()
                    .filter(PublicationSettlement.RULES::contains)
                    .toList();
            if (!manifest.module().equals(receipt.module())
                    || receipt.materials().isEmpty()
                    || !selected.equals(receipt.ruleResults().stream()
                            .map(RuleResult::ruleId)
                            .toList())) {
                throw new IllegalStateException("Incomplete publication settlement");
            }
            measured.addAll(receipt.ruleResults());
        }
        var rules = new ModuleRuleBindings(
                enabled.stream()
                        .filter(id -> measured.stream()
                                .noneMatch(result -> result.ruleId().equals(id)))
                        .toList(),
                loader);
        var taskInventory = new HashMap<Partition, Set<String>>();
        fileInventory(directory, InputKind.JAVA_SOURCE, getCompilerSources().get(), taskInventory);
        fileInventory(directory, InputKind.TEXT_BUILD, getGroovySources().get(), taskInventory);
        fileInventory(directory, InputKind.ARCHIVE, getArchiveOutputs().get(), taskInventory);
        getClassDirectories()
                .get()
                .forEach((key, roots) -> taskInventory.put(
                        new Partition(InputKind.CLASS_FILES, key),
                        PreWeaveClassInput.binaryNames(roots.getFiles().getFiles())));
        boolean determinismEnabled = enabled.contains(TestDeterminism.ID);
        if (determinismEnabled && !getDeterminismManifest().get().equals(GuardReportJson.fingerprint(manifest))) {
            throw new IllegalStateException("Changed test compiler manifest " + manifest.module());
        }
        var coverage = determinismEnabled
                ? DeterminismInputs.verify(
                        directory, manifest, getDeterminismInputs().get(), taskInventory)
                : new DeterminismInputs.Coverage();
        var results = settle(
                directory,
                getModuleBuildDirectory().get().getAsFile().toPath(),
                manifest,
                rules,
                ServiceLoader.load(InputAdapter.class, loader),
                taskInventory,
                coverage,
                getArchiveOwner().get());
        if (determinismEnabled) {
            var result = results.stream()
                    .filter(rule -> TestDeterminism.ID.equals(rule.ruleId()))
                    .findFirst()
                    .orElseThrow();
            GuardReportJson.write(
                    getDeterminismReport().get().getAsFile().toPath(),
                    Map.of(
                            "schemaVersion",
                            1,
                            "module",
                            manifest.module(),
                            "ruleResult",
                            result,
                            "partitions",
                            coverage.complete()));
        }
        measured.addAll(results);
        results = List.copyOf(measured);
        GuardReportJson.write(
                getDispatchReport().get().getAsFile().toPath(),
                Map.of("schemaVersion", 1, "module", manifest.module(), "ruleResults", results));
        for (var result : results) {
            for (var finding : result.findings()) {
                getLogger().lifecycle("{} {} {}", result.ruleId(), finding.symbol(), finding.occurrenceKind());
            }
        }
        if (results.stream()
                .flatMap(result -> result.findings().stream())
                .anyMatch(finding -> finding.severity() == StaticCheckSeverity.ERROR)) {
            throw new IllegalStateException("Module guard findings in " + manifest.module());
        }
    }

    private static void fileInventory(
            Path directory, InputKind kind, Map<String, GuardInputFiles> files, Map<Partition, Set<String>> inventory) {
        files.forEach((key, source) -> inventory.put(
                new Partition(kind, key),
                source.getFiles().getFiles().stream()
                        .map(file ->
                                directory.relativize(file.toPath()).toString().replace(java.io.File.separatorChar, '/'))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet())));
    }

    public static List<RuleResult> settle(
            Path directory,
            Path build,
            Manifest manifest,
            ModuleRuleBindings rules,
            Iterable<InputAdapter> installed,
            ArchiveFormatViews.Owner archives) {
        return settle(
                directory, build, manifest, rules, installed, Map.of(), new DeterminismInputs.Coverage(), archives);
    }

    private static List<RuleResult> settle(
            Path directory,
            Path build,
            Manifest manifest,
            ModuleRuleBindings rules,
            Iterable<InputAdapter> installed,
            Map<Partition, Set<String>> taskInventory,
            DeterminismInputs.Coverage coverage,
            ArchiveFormatViews.Owner archives) {
        if (!manifest.selection().containsAll(rules.selected().keySet())) {
            throw new IllegalArgumentException("Undeclared rule selection");
        }
        var localRules = List.copyOf(rules.selected().values());
        var adapters = new ArrayList<InputAdapter>();
        installed.forEach(adapters::add);
        var receipts = new HashMap<Partition, Observation>();
        var owners = new HashMap<Partition, InputAdapter>();
        var scopes = new HashMap<Partition, Scope>();
        for (var scope : manifest.partitions()) {
            boolean used = localRules.stream().anyMatch(rule -> coverage.applies(rule, scope));
            if (!used) {
                continue;
            }
            var candidates = adapters.stream()
                    .filter(adapter -> adapter.input() == scope.input())
                    .toList();
            if (candidates.isEmpty()) {
                throw new IllegalStateException("Missing input adapter " + scope.input());
            }
            boolean enumerated = false;
            for (var adapter : candidates) {
                var inventory = adapter.inventory(directory, manifest, scope, taskInventory);
                enumerated |= !inventory.isEmpty();
                for (var row : inventory.entrySet()) {
                    var partition = row.getKey();
                    var observed = coverage.empty(partition) && adapter instanceof CompilerInputAdapter compiler
                            ? compiler.readEmpty(directory, build, manifest, partition)
                            : adapter.read(directory, build, manifest, partition, archives, row.getValue());
                    if (partition.input() != scope.input()
                            || scopes.putIfAbsent(partition, scope) != null
                            || observed.context().sourceSet().orElseThrow() != scope.sourceSet()
                            || !observed.targets().equals(row.getValue())
                            || observed.targets().isEmpty()
                                    != observed.emptyCondition().isPresent()) {
                        throw new IllegalStateException("Incomplete or ambiguous receipt for " + partition);
                    }
                    coverage.record(partition, adapter, observed);
                    receipts.put(partition, observed);
                    owners.put(partition, adapter);
                }
            }
            if (!enumerated) {
                throw new IllegalStateException("Missing expected partitions for " + scope);
            }
        }
        var bindings = new ArrayList<RuleExecution.Binding>();
        var tables = new HashSet<TableRequirement>();
        var facts = new HashMap<FactKey<?>, PartitionFacts<?>>();
        var contexts = new HashMap<Partition, CheckContext>();
        receipts.forEach((partition, receipt) -> contexts.put(partition, receipt.context()));
        var offered = new HashSet<FactKey<?>>();
        for (var adapter : adapters) {
            for (var fact : adapter.providedFacts()) {
                if (fact.input() != adapter.input() || !offered.add(fact)) {
                    throw new IllegalStateException("Duplicate or wrong input producer for " + fact);
                }
            }
        }
        var producers = new ModuleFactInputs(directory, manifest.module(), offered);
        for (var rule : localRules) {
            var declaration = rule.declaration();
            if (!declaration.scope().moduleRoles().contains(manifest.moduleRole())) {
                throw new IllegalStateException("Rule outside module scope " + rule.id());
            }
            for (var table : declaration.requiredTables()) {
                ModuleTableBindings.find(directory, manifest.module(), table)
                        .orElseThrow(() -> new IllegalStateException("Missing required table " + table));
                tables.add(table);
            }
            var partitions = new HashSet<Partition>();
            var settlement = new ArrayList<Partition>();
            scopes.forEach((partition, scope) -> {
                if (coverage.applies(rule, scope)) {
                    var observed = Objects.requireNonNull(receipts.get(partition));
                    observed.emptyCondition().ifPresent(condition -> {
                        if (!coverage.empty(partition)
                                || !declaration
                                        .allowedEmptyInputs()
                                        .contains(new EmptyInput(scope.input(), partition.partitionKey(), condition))) {
                            throw new IllegalStateException("Unexpected empty partition " + partition);
                        }
                    });
                    partitions.add(partition);
                    if (partition.input() == declaration.settlementInput() && observed.settlement()) {
                        settlement.add(partition);
                    }
                }
            });
            if (settlement.isEmpty()) {
                throw new IllegalStateException("Expected one settlement input for " + rule.id());
            }
            for (var key : declaration.requiredFacts()) {
                facts.computeIfAbsent(key, unused -> producers.collect(key, contexts, merger(owners)));
            }
            bindings.add(new RuleExecution.Binding(rule, partitions, java.util.Collections.min(settlement)));
        }
        var upstream = producers.nativeResults(localRules, contexts);
        return RuleExecution.settle(
                new RuleExecution.Inputs(manifest.module(), contexts, facts, tables, upstream.keySet(), upstream),
                bindings);
    }

    private static ModuleFactInputs.Merger merger(Map<Partition, InputAdapter> owners) {
        return new ModuleFactInputs.Merger() {
            @Override
            public <T> T merge(FactKey<T> key, Set<Partition> partitions, List<T> values) {
                var distinct = partitions.stream().map(owners::get).collect(java.util.stream.Collectors.toSet());
                if (distinct.size() != 1 || distinct.contains(null)) {
                    throw new IllegalStateException("Fact partitions are not served by one input adapter");
                }
                return distinct.iterator().next().merge(key, values);
            }
        };
    }
}
