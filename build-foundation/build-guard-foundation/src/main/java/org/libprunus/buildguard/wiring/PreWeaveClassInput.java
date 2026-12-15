package org.libprunus.buildguard.wiring;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.gradle.api.Project;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.Sync;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.AbstractCompile;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.classfile.BytecodeReferences;
import org.libprunus.buildguard.classfile.SelectedArtifactOrigins;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.source.ClassSurface;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.InputNode;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.PartitionFacts.Partition;
import org.libprunus.buildguard.source.SourcePosition;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.ProjectTables;
import org.libprunus.buildguard.table.TableRole;

public final class PreWeaveClassInput implements ModuleGuardHost.InputAdapter {
    static void install(Project project, ModuleRuleBindings.Manifest manifest, TaskProvider<ModuleGuardHost> host) {
        var directory = project.getLayout().getProjectDirectory().getAsFile().toPath();
        var factBindings = ModuleTableBindings.facts(directory, manifest.module());
        var originPartitions = factBindings.getOrDefault(SelectedArtifactOrigins.KEY.producerId(), List.of()).stream()
                .filter(row -> row.schemaId().equals(SelectedArtifactOrigins.KEY.schemaId()))
                .map(ModuleTableBindings.FactBinding::partitionKey)
                .collect(Collectors.toUnmodifiableSet());
        var rows = factBindings.values().stream()
                .flatMap(List::stream)
                .filter(row ->
                        row.input() == InputKind.CLASS_FILES && !row.task().equals(CheckPublicationContents.TASK))
                .collect(Collectors.groupingBy(ModuleTableBindings.FactBinding::task));
        var tasks = project.getTasks();
        rows.forEach((producer, contributions) -> {
            var snapshot = tasks.register(producer, Sync.class, task -> {
                task.into(project.getLayout().getBuildDirectory().dir("build-guards/classes/" + producer));
                task.setDuplicatesStrategy(DuplicatesStrategy.FAIL);
            });
            var mapped = new HashSet<String>();
            for (var row : contributions) {
                if (!mapped.add(row.partitionKey())) {
                    continue;
                }
                var compiler = manifest.partitions().stream()
                        .filter(scope -> scope.input() == InputKind.CLASS_FILES
                                && scope.sourceSet() == row.sourceSet()
                                && scope.origin() == row.origin())
                        .map(ModuleRuleBindings.Scope::task)
                        .distinct()
                        .toList();
                if (compiler.size() != 1) {
                    throw new IllegalArgumentException(
                            "Missing or ambiguous compile task mapping for class source set");
                }
                var set = project.getExtensions().getByType(SourceSetContainer.class).stream()
                        .filter(candidate -> candidate.getCompileJavaTaskName().equals(compiler.getFirst())
                                || candidate.getCompileTaskName("groovy").equals(compiler.getFirst()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Missing class source set for " + compiler));
                if (originPartitions.contains(row.partitionKey())) {
                    CollectArtifactOrigins.install(project, set, row, host);
                }
                var roots = project.getObjects().newInstance(GuardInputFiles.class);
                for (var name : List.of(set.getCompileJavaTaskName(), set.getCompileTaskName("groovy"))) {
                    if (tasks.getNames().contains(name)) {
                        roots.getFiles()
                                .from(tasks.named(name, AbstractCompile.class)
                                        .flatMap(AbstractCompile::getDestinationDirectory));
                    }
                }
                var relative = row.sourceSet().name() + "/" + row.origin().name();
                if (row.sourceSet() == SourceSetRole.MAIN && row.origin() == Origin.PRODUCTION) {
                    var output = project.getLayout()
                            .getBuildDirectory()
                            .dir("build-guards/classes/" + producer + "/" + relative);
                    project.getExtensions()
                            .getExtraProperties()
                            .set("prunusPreWeaveMain", snapshot.map(task -> output.get()));
                }
                snapshot.configure(task -> task.from(roots.getFiles(), copy -> {
                    copy.into(relative);
                    copy.include("**/*.class");
                }));
                host.configure(task -> task.getClassDirectories().put(row.partitionKey(), roots));
            }
            tasks.named(name -> manifest.taskRoles().get(name) == org.libprunus.buildguard.source.TaskRole.AOT)
                    .configureEach(task -> task.dependsOn(snapshot));
            host.configure(task -> {
                task.dependsOn(snapshot);
                task.getInputs().files(snapshot);
            });
        });
    }

    static Set<String> binaryNames(Set<File> roots) {
        var names = new TreeSet<String>();
        for (var root : roots) {
            var directory = root.toPath();
            if (Files.notExists(directory)) {
                continue;
            }
            try (var files = Files.walk(directory)) {
                files.filter(Files::isRegularFile)
                        // ArchUnit imports binary types. The JPMS descriptor remains in the physical snapshot.
                        .filter(file -> !file.getFileName().toString().equals("module-info.class"))
                        .map(directory::relativize)
                        .map(Path::toString)
                        .filter(name -> name.endsWith(".class"))
                        .forEach(name -> {
                            if (!names.add(name.substring(0, name.length() - 6).replace(File.separatorChar, '.'))) {
                                throw new IllegalStateException("Ambiguous binary in compiler outputs");
                            }
                        });
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        return names;
    }

    @Override
    public InputKind input() {
        return InputKind.CLASS_FILES;
    }

    @Override
    public Set<FactKey<?>> providedFacts() {
        return Set.of(ClassSurface.CLASSES, BytecodeReferences.KEY, SelectedArtifactOrigins.KEY);
    }

    @Override
    public Map<Partition, Set<String>> inventory(
            Path directory,
            ModuleRuleBindings.Manifest manifest,
            ModuleRuleBindings.Scope scope,
            Map<Partition, Set<String>> taskInventory) {
        var result = new HashMap<Partition, Set<String>>();
        ModuleTableBindings.facts(directory, manifest.module()).values().stream()
                .flatMap(List::stream)
                .filter(row -> row.input() == input()
                        && row.sourceSet() == scope.sourceSet()
                        && row.origin() == scope.origin())
                .forEach(row -> {
                    var partition = new Partition(input(), row.partitionKey());
                    result.put(
                            partition,
                            Objects.requireNonNull(taskInventory.get(partition), "Missing raw class inventory"));
                });
        return result;
    }

    @Override
    public ModuleGuardHost.Observation read(
            Path directory,
            Path build,
            ModuleRuleBindings.Manifest manifest,
            Partition partition,
            ArchiveFormatViews.Owner archives,
            Set<String> targets) {
        var row = ModuleTableBindings.facts(directory, manifest.module()).values().stream()
                .flatMap(List::stream)
                .filter(binding ->
                        binding.input() == input() && binding.partitionKey().equals(partition.partitionKey()))
                .findFirst()
                .orElseThrow();
        var root = ModuleTableBindings.managed(
                build,
                "build-guards/classes/" + row.task() + "/" + row.sourceSet().name() + "/"
                        + row.origin().name());
        var classes = new ClassFileImporter().importPath(root);
        var nodes = classes.stream().map(ClassNode::new).toList();
        var names = classes.stream().map(JavaClass::getName).collect(Collectors.toUnmodifiableSet());
        var model = new NodeListInputView(
                input(),
                () -> Files.isRegularFile(ModuleTableBindings.managed(
                                build, CollectArtifactOrigins.receiptPath(row.partitionKey())))
                        ? Set.of(
                                ClassSurface.CLASSES.producerId(),
                                BytecodeReferences.KEY.producerId(),
                                SelectedArtifactOrigins.KEY.producerId())
                        : Set.of(ClassSurface.CLASSES.producerId(), BytecodeReferences.KEY.producerId()),
                nodes,
                type -> {
                    if (type == SelectedArtifactOrigins.class) {
                        var receipt = GuardReportJson.read(
                                ModuleTableBindings.managed(
                                        build, CollectArtifactOrigins.receiptPath(row.partitionKey())),
                                CollectArtifactOrigins.Receipt.class);
                        if (!row.task().equals(receipt.task())
                                || !row.partitionKey().equals(receipt.partition())) {
                            throw new IllegalStateException(
                                    "Resolved artifacts belong to a different compiler partition");
                        }
                        var classpaths = receipt.origins().classpaths();
                        if (classpaths.size() != 1
                                || !classpaths.getFirst().partition().equals(row.partitionKey())
                                || !classpaths
                                        .getFirst()
                                        .consumer()
                                        .projectPath()
                                        .equals(manifest.module())) {
                            throw new IllegalStateException(
                                    "Resolved classpath owner differs from its compiler partition");
                        }
                        return receipt.origins();
                    }
                    if (type == BytecodeReferences.class) {
                        return BytecodeReferences.read(root, names);
                    }
                    return classes;
                });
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
                Optional.of((type, parent) -> classes.get(type).isAssignableTo(parent)),
                model,
                tables,
                (kind, key) -> kind == SymbolKind.TYPE && names.contains(key)
                        ? Optional.of(ClassSurface.symbol(classes.get(key)))
                        : Optional.empty());
        return new ModuleGuardHost.Observation(
                context, names, names.isEmpty() ? Optional.of("no-classes") : Optional.empty(), true);
    }

    @Override
    public <T> T merge(FactKey<T> key, List<T> contributions) {
        if (key.equals(SelectedArtifactOrigins.KEY)) {
            return key.valueType()
                    .cast(new SelectedArtifactOrigins(contributions.stream()
                            .map(SelectedArtifactOrigins.class::cast)
                            .flatMap(part -> part.classpaths().stream())
                            .toList()));
        }
        if (key.equals(BytecodeReferences.KEY)) {
            return key.valueType()
                    .cast(new BytecodeReferences(contributions.stream()
                            .map(BytecodeReferences.class::cast)
                            .flatMap(part -> part.references().stream())
                            .toList()));
        }
        if (!key.equals(ClassSurface.CLASSES) || contributions.size() != 1) {
            throw new IllegalStateException("Expected one complete production class index");
        }
        return contributions.getFirst();
    }

    private record ClassNode(JavaClass type) implements InputNode {
        public String kind() {
            return "class";
        }

        public Optional<Symbol> enclosingSymbol() {
            return Optional.of(ClassSurface.symbol(type));
        }

        public Optional<SourcePosition> position() {
            return Optional.empty();
        }
    }
}
