package org.libprunus.buildguard.wiring;

import java.io.File;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarFile;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.SetProperty;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.archive.FinalArchiveContents;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.report.PublicationSettlement;
import org.libprunus.buildguard.rule.CheckContext;
import org.libprunus.buildguard.rule.RuleExecution;
import org.libprunus.buildguard.rule.RuleResult;
import org.libprunus.buildguard.source.ArchiveSurface;
import org.libprunus.buildguard.source.DevelopmentObjects;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.PartitionFacts;
import org.libprunus.buildguard.source.ResolvedComponent;
import org.libprunus.buildguard.source.ResolvedReferences;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleTableBindings;
import org.libprunus.buildguard.table.ProjectTables;
import org.libprunus.buildguard.table.TableRequirement;
import org.libprunus.buildguard.table.TableRole;

@DisableCachingByDefault(because = "Admission observes the current publication candidate")
public abstract class CheckPublicationContents extends DefaultTask {
    public static final String TASK = "checkPublicationContents";
    public static final String RECEIPT = "build-guards/publication/verified.json";

    @Classpath
    public abstract ConfigurableFileCollection getCompiledClasses();

    @Nested
    public abstract ListProperty<PublicationClassReferences.Artifact> getCompileSelection();

    @Nested
    public abstract ListProperty<PublicationClassReferences.Artifact> getRuntimeSelection();

    record Seeds(Set<String> seedSources) {}

    @Nested
    public abstract ListProperty<PublicationClassReferences.Artifact> getFixtureRuntimeSelection();

    @Internal
    public abstract DirectoryProperty getRoot();

    @Internal
    public abstract Property<ArchiveFormatViews.Owner> getArchives();

    @org.gradle.api.tasks.InputFiles
    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getJavaSources();

    @Input
    public abstract Property<String> getModule();

    @Input
    public abstract Property<String> getBuildPath();

    @Input
    public abstract ListProperty<String> getRules();

    @Input
    public abstract MapProperty<String, String> getRoots();

    @Input
    public abstract MapProperty<String, String> getResourceRoots();

    @Input
    public abstract MapProperty<String, String> getCopies();

    @Input
    public abstract MapProperty<String, String> getOwners();

    @Input
    public abstract MapProperty<String, String> getFixtureArtifacts();

    @Input
    public abstract MapProperty<String, String> getPoms();

    @Input
    public abstract MapProperty<String, String> getMetadata();

    @Input
    public abstract SetProperty<String> getRuntimeComponents();

    @Input
    public abstract Property<String> getProcessedResources();

    @Input
    public abstract Property<String> getResourceTask();

    @Internal
    public abstract RegularFileProperty getResourceReceipt();

    @Classpath
    public abstract ConfigurableFileCollection getDefinitionArchives();

    @OutputFile
    public abstract RegularFileProperty getReceipt();

    @TaskAction
    public void verify() throws IOException {
        Path receipt = getReceipt().get().getAsFile().toPath();
        Files.deleteIfExists(receipt);
        Path root = getRoot().get().getAsFile().toPath();
        String module = getModule().get();
        var manifest = ModuleRuleBindings.Manifest.read(root, module);
        var tables = new ProjectTables() {
            public <T> T require(TableRole role, Class<T> type) {
                return Objects.requireNonNull(
                                Objects.requireNonNull(manifest.tableBindings()).get(role))
                        .read(root, type);
            }
        };
        var objects = new PublicationObjectSources(
                getRules().get().contains(PublicationSettlement.DATA_RULE)
                        ? tables.require(TableRole.RULE_DATA, Seeds.class).seedSources()
                        : Set.of());
        for (var file : getDefinitionArchives()) {
            try (var jar = new JarFile(file)) {
                String source = "external:" + file.getName();
                objects.origin(source, Origin.EXTERNAL);
                jar.stream()
                        .filter(entry -> !entry.isDirectory())
                        .forEach(entry -> objects.plugin(entry.getName(), source));
            }
        }
        for (var registered : getResourceRoots().get().entrySet()) {
            Path directory = ModuleTableBindings.managed(root, registered.getKey());
            if (Files.notExists(directory)) continue;
            try (var files = Files.walk(directory)) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    String name = directory.relativize(file).toString().replace(File.separatorChar, '/');
                    objects.resource(
                            root, registered.getKey() + "/" + name, name, Origin.valueOf(registered.getValue()));
                }
            }
        }
        var resourceFile = getResourceReceipt().get().getAsFile().toPath();
        var processed = Files.exists(resourceFile)
                ? GuardReportJson.read(resourceFile, PublicationCopySources.Receipt.class)
                : new PublicationCopySources.Receipt(getResourceTask().get(), Map.of());
        if (!processed.task().equals(getResourceTask().get()))
            throw new IllegalStateException("Wrong resource producer");
        for (var resource : processed.sources().entrySet()) {
            objects.resource(root, resource.getValue(), resource.getKey(), origin(resource.getValue()));
        }
        for (var file : getJavaSources()) {
            String source = root.relativize(file.toPath()).toString().replace(File.separatorChar, '/');
            objects.origin(source, origin(source));
        }
        PublicationJavaObjects.read(root, getJavaSources().getFiles(), objects);
        objects.registeredSeeds(root);
        var materials = new TreeMap<String, String>();
        var expected = new HashSet<Symbol>();
        var indexed = new HashMap<Symbol, ArchiveSurface.Entry>();
        var variant = new ResolvedReferences.Variant(
                new ResolvedComponent.Project(getBuildPath().get(), module), "main", SourceSetRole.MAIN);
        var fixtureVariant = new ResolvedReferences.Variant(
                new ResolvedComponent.Project(getBuildPath().get(), module),
                "test-fixtures",
                SourceSetRole.TEST_FIXTURES);
        var descriptorTypes = new HashMap<String, ResolvedReferences.Target>();
        var fixtureDescriptorTypes = new HashMap<String, ResolvedReferences.Target>();
        var rawReferences = new ArrayList<ResolvedReferences.Edge>();
        boolean resolve = getRules().get().contains(PublicationSettlement.FIXTURE_RULE);
        try (var compiled = new PublicationClassReferences();
                var published = new PublicationClassReferences()) {
            if (resolve) {
                for (var file : getCompiledClasses()) if (file.isDirectory()) compiled.add(file.toPath(), variant);
                for (String path : getCopies().get().keySet())
                    published.add(
                            ModuleTableBindings.managed(root, path),
                            getFixtureArtifacts().get().containsKey(path) ? fixtureVariant : variant);
                for (var artifact : getRuntimeSelection().get())
                    published.add(
                            artifact.getFile().getSingleFile().toPath(),
                            artifact.getVariant().get());
                for (var artifact : getFixtureRuntimeSelection().get())
                    published.add(
                            artifact.getFile().getSingleFile().toPath(),
                            artifact.getVariant().get());
                for (var artifact : getCompileSelection().get()) {
                    var path = artifact.getFile().getSingleFile().toPath();
                    compiled.add(path, artifact.getVariant().get());
                    published.add(path, artifact.getVariant().get());
                }
                for (var file : getCompiledClasses()) {
                    if (!file.isDirectory()) continue;
                    try (var files = Files.walk(file.toPath())) {
                        for (var path : files.filter(Files::isRegularFile)
                                .filter(item -> item.toString().endsWith(".class"))
                                .toList())
                            rawReferences.addAll(
                                    compiled.edges(variant, ClassFile.of().parse(path)));
                    }
                }
            }
            for (var archive : getCopies().get().entrySet()) {
                String path = archive.getKey();
                var copy = GuardReportJson.read(
                        ModuleTableBindings.managed(root, archive.getValue()), PublicationCopySources.Receipt.class);
                if (!copy.task().equals(getOwners().get().get(path)))
                    throw new IllegalStateException("Wrong archive producer");
                boolean fixtureArtifact = getFixtureArtifacts().get().containsKey(path);
                var entryVariant = fixtureArtifact ? fixtureVariant : variant;
                var entryTypes = fixtureArtifact ? fixtureDescriptorTypes : descriptorTypes;
                var registration =
                        getArchives().get().registerOutput(ModuleTableBindings.managed(root, path), copy.task());
                var actual = FinalArchiveContents.read(registration, 1 << 20);
                materials.put(path, actual.fingerprint());
                var sources = new HashMap<>(copy.sources());
                for (var name : sources.keySet()) expected.add(entry(path + "!/" + name));
                for (var item : actual.entries().entrySet()) {
                    String name = item.getKey();
                    String source = Objects.requireNonNull(sources.get(name), "Unregistered final entry: " + name);
                    String prefix = getProcessedResources().get() + "/";
                    if (source.startsWith(prefix))
                        source = Objects.requireNonNull(
                                processed.sources().get(source.substring(prefix.length())),
                                "Unregistered processed resource");
                    objects.origin(source, origin(source));
                    var content = registration.archive().read(name, 64 << 20);
                    var channel = item.getValue().channel();
                    var classReferences = List.<ResolvedReferences.Edge>of();
                    if (resolve && channel == ArchiveSurface.Channel.CLASS) {
                        var bytes = new byte[content.remaining()];
                        content.duplicate().get(bytes);
                        classReferences =
                                published.edges(entryVariant, ClassFile.of().parse(bytes));
                    }
                    if (resolve && channel == ArchiveSurface.Channel.SERVICE) {
                        String type = name.substring("META-INF/services/".length());
                        entryTypes.put(type, published.resolve(new Symbol(SymbolKind.TYPE, type)));
                    }
                    var references = objects.references(channel, content);
                    var lines = new ArrayList<String>();
                    for (var descriptor : item.getValue().providers()) {
                        if (resolve)
                            entryTypes.put(
                                    descriptor.target(),
                                    published.resolve(new Symbol(SymbolKind.TYPE, descriptor.target())));
                        while (lines.size() < descriptor.line() - 1) lines.add("");
                        lines.add(descriptor.target());
                    }
                    indexed.put(
                            entry(path + "!/" + name),
                            ArchiveSurface.Entry.builder()
                                    .variant(entryVariant)
                                    .path(name)
                                    .channel(item.getValue().channel())
                                    .sources(Set.of(source))
                                    .objectReferences(references)
                                    .classReferences(classReferences)
                                    .descriptorLines(lines)
                                    .build());
                }
            }
        }
        if (getPoms().get().isEmpty()
                || !getPoms().get().keySet().equals(getMetadata().get().keySet())
                || materials.isEmpty()) throw new IllegalStateException("Missing publication registration");
        for (var publication : getPoms().get().entrySet()) {
            String pom = publication.getValue();
            addDescriptor(root, pom, ArchiveSurface.Channel.POM, materials, expected, indexed, variant, objects);
            String metadata = Objects.requireNonNull(getMetadata().get().get(publication.getKey()));
            if (Files.isRegularFile(ModuleTableBindings.managed(root, metadata))) {
                addDescriptor(
                        root,
                        metadata,
                        ArchiveSurface.Channel.VARIANT_METADATA,
                        materials,
                        expected,
                        indexed,
                        variant,
                        objects);
            } else if (Files.readString(ModuleTableBindings.managed(root, pom))
                    .contains("published-with-gradle-metadata")) {
                throw new IllegalStateException("Missing published Gradle metadata");
            }
        }
        for (String coordinate : getRuntimeComponents().get()) {
            String source = "runtime:" + coordinate;
            objects.origin(source, Origin.EXTERNAL);
            var key = entry(source);
            expected.add(key);
            indexed.put(
                    key,
                    ArchiveSurface.Entry.builder()
                            .variant(variant)
                            .path(coordinate)
                            .channel(ArchiveSurface.Channel.RUNTIME_COMPONENT)
                            .sources(Set.of(source))
                            .objectReferences(objects.references(coordinate))
                            .build());
        }
        var resolvedTypes = new HashMap<ResolvedReferences.Variant, Map<String, ResolvedReferences.Target>>();
        resolvedTypes.put(variant, descriptorTypes);
        if (!getFixtureArtifacts().get().isEmpty()) resolvedTypes.put(fixtureVariant, fixtureDescriptorTypes);
        var surface = new ArchiveSurface(expected, indexed, resolvedTypes);
        var results = settle(
                root,
                manifest,
                tables,
                Map.of(
                        ArchiveSurface.FACT,
                        surface,
                        DevelopmentObjects.FACT,
                        objects.facts(),
                        ResolvedReferences.CLASSES,
                        new ResolvedReferences(rawReferences)));
        for (var result : results) {
            for (var finding : result.findings())
                getLogger().error("{} {} {}", result.ruleId(), finding.symbol(), finding.message());
        }
        if (results.stream().anyMatch(result -> !result.findings().isEmpty()))
            throw new IllegalStateException("Publication guard findings in " + module);
        GuardReportJson.write(
                receipt,
                new PublicationSettlement(
                        module, materials, getRuntimeComponents().get(), results));
    }

    private Origin origin(String source) {
        return getRoots().get().entrySet().stream()
                .filter(row -> source.equals(row.getKey()) || source.startsWith(row.getKey() + "/"))
                .max(Comparator.comparingInt(row -> row.getKey().length()))
                .map(row -> Origin.valueOf(row.getValue()))
                .orElseThrow(() -> new IllegalStateException("Unknown publication entry source: " + source));
    }

    private static Symbol entry(String name) {
        return new Symbol(SymbolKind.ARCHIVE_ENTRY, name);
    }

    private static void addDescriptor(
            Path root,
            String path,
            ArchiveSurface.Channel channel,
            Map<String, String> materials,
            Set<Symbol> expected,
            Map<Symbol, ArchiveSurface.Entry> indexed,
            ResolvedReferences.Variant variant,
            PublicationObjectSources objects)
            throws IOException {
        var file = ModuleTableBindings.managed(root, path);
        if (Files.size(file) > (16 << 20)) throw new IllegalArgumentException("Oversized publication descriptor");
        byte[] content = Files.readAllBytes(file);
        try {
            materials.put(
                    path,
                    HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        var key = entry(path);
        objects.origin(path, Origin.GENERATED);
        expected.add(key);
        indexed.put(
                key,
                ArchiveSurface.Entry.builder()
                        .variant(variant)
                        .path(path)
                        .channel(channel)
                        .sources(Set.of(path))
                        .objectReferences(objects.references(new String(content, StandardCharsets.UTF_8)))
                        .build());
    }

    private List<RuleResult> settle(
            Path root, ModuleRuleBindings.Manifest manifest, ProjectTables tables, Map<FactKey<?>, Object> measured) {
        var rules = new ModuleRuleBindings(getRules().get(), CheckPublicationContents.class.getClassLoader());
        var facts = new HashMap<FactKey<?>, PartitionFacts<?>>();
        var contexts = new HashMap<PartitionFacts.Partition, CheckContext>();
        var bindings = new ArrayList<RuleExecution.Binding>();
        var requiredTables = new HashSet<TableRequirement>();
        var rows = ModuleTableBindings.facts(root, manifest.module());
        for (var rule : rules.selected().values()) {
            var declaration = rule.declaration();
            if (!declaration.scope().moduleRoles().contains(manifest.moduleRole())
                    || !manifest.selection().contains(rule.id()))
                throw new IllegalStateException("Rule outside selected module");
            var partitions = new HashSet<PartitionFacts.Partition>();
            for (var key : declaration.requiredFacts()) {
                var matching = rows.getOrDefault(key.producerId(), List.of()).stream()
                        .filter(row -> row.schemaId().equals(key.schemaId()))
                        .toList();
                if (matching.size() != 1)
                    throw new IllegalStateException("Missing or ambiguous publication fact binding: " + key);
                var row = matching.getFirst();
                if (!manifest.partitions()
                                .contains(new ModuleRuleBindings.Scope(
                                        row.input(), row.sourceSet(), row.origin(), row.task()))
                        || manifest.taskRoles().get(getName()) != TaskRole.GUARD_INPUT
                        || !row.task().equals(getName())
                        || row.sourceSet() != SourceSetRole.MAIN
                        || row.origin() != Origin.PRODUCTION
                        || row.input() != key.input())
                    throw new IllegalStateException("Wrong publication fact partition: " + row);
                var partition = new PartitionFacts.Partition(row.input(), row.partitionKey());
                partitions.add(partition);
                var value = Objects.requireNonNull(measured.get(key));
                facts.put(key, measured(key, partition, value));
                contexts.put(
                        partition,
                        new CheckContext(
                                manifest.module(),
                                row.input(),
                                Optional.of(row.sourceSet()),
                                Optional.empty(),
                                new NodeListInputView(
                                        key.input(), () -> Set.of(key.producerId()), List.of(), type -> value),
                                tables,
                                (kind, name) -> Optional.empty()));
            }
            requiredTables.addAll(declaration.requiredTables());
            bindings.add(new RuleExecution.Binding(
                    rule,
                    partitions,
                    partitions.stream()
                            .filter(partition -> partition.input() == declaration.settlementInput())
                            .findFirst()
                            .orElseThrow()));
        }
        return RuleExecution.settle(
                new RuleExecution.Inputs(manifest.module(), contexts, facts, requiredTables, Set.of(), Map.of()),
                bindings);
    }

    private static <T> PartitionFacts<T> measured(FactKey<T> key, PartitionFacts.Partition partition, Object value) {
        return new PartitionFacts<>(
                key, Set.of(partition), Map.of(partition, key.valueType().cast(value)), List::getFirst);
    }
}
