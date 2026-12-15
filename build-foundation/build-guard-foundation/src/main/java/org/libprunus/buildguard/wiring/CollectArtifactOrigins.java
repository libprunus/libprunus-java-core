package org.libprunus.buildguard.wiring;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.gradle.api.DefaultTask;
import org.gradle.api.Named;
import org.gradle.api.Project;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.TaskProvider;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.classfile.SelectedArtifactOrigins;
import org.libprunus.buildguard.classfile.SelectedArtifactOrigins.Capability;
import org.libprunus.buildguard.classfile.SelectedArtifactOrigins.Selection;
import org.libprunus.buildguard.classfile.SelectedArtifactOrigins.Variant;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.source.ResolvedComponent;
import org.libprunus.buildguard.table.ModuleTableBindings;

@CacheableTask
public abstract class CollectArtifactOrigins extends DefaultTask {
    public interface Artifact {
        @Internal
        Property<ResolvedComponent> getOwner();

        @Internal
        Property<Variant> getVariant();

        @Input
        Property<String> getArtifactName();

        @InputFiles
        @PathSensitive(PathSensitivity.RELATIVE)
        ConfigurableFileCollection getContent();

        @Input
        default String getIdentity() {
            return GuardReportJson.fingerprint(
                    java.util.List.of(getOwner().get(), getVariant().get()));
        }
    }

    public record Receipt(String task, String partition, SelectedArtifactOrigins origins) {}

    @Nested
    public abstract ListProperty<Artifact> getArtifacts();

    @Input
    public abstract Property<String> getSourcePartition();

    @Input
    public abstract Property<String> getSnapshotTask();

    @Internal
    public abstract Property<ResolvedComponent.Project> getConsumer();

    @Input
    public String getConsumerIdentity() {
        return GuardReportJson.fingerprint(getConsumer().get());
    }

    @Internal
    public abstract Property<ArchiveFormatViews.Owner> getArchiveOwner();

    @OutputFile
    public abstract RegularFileProperty getReceipt();

    static String receiptPath(String partition) {
        return "build-guards/variants/" + partition + "/components.json";
    }

    static void install(
            Project project,
            SourceSet sourceSet,
            ModuleTableBindings.FactBinding row,
            TaskProvider<ModuleGuardHost> host) {
        var objects = project.getObjects();
        var configuration = project.getConfigurations().named(sourceSet.getCompileClasspathConfigurationName());
        var selected = configuration
                .flatMap(value -> value.getIncoming().getArtifacts().getResolvedArtifacts())
                .map(artifacts -> artifacts.stream()
                        .map(result -> {
                            var artifact = objects.newInstance(Artifact.class);
                            artifact.getOwner()
                                    .set(ResolvedComponent.from(result.getId().getComponentIdentifier()));
                            artifact.getVariant().set(variant(result));
                            artifact.getArtifactName().set(result.getFile().getName());
                            artifact.getContent().from(result.getFile());
                            return artifact;
                        })
                        .sorted(Comparator.comparing(Artifact::getIdentity)
                                .thenComparing(
                                        artifact -> artifact.getArtifactName().get()))
                        .toList());
        var archives = ArchiveFormatViews.owner(project);
        var task = project.getTasks()
                .register(
                        row.task() + row.sourceSet().name() + row.origin().name() + "Origins",
                        CollectArtifactOrigins.class,
                        capture -> {
                            capture.dependsOn(configuration.map(
                                    value -> value.getIncoming().getArtifacts().getArtifactFiles()));
                            capture.getArchiveOwner().set(archives);
                            capture.usesService(archives);
                            capture.getArtifacts().set(selected);
                            capture.getConsumer()
                                    .set(configuration
                                            .flatMap(value -> value.getIncoming()
                                                    .getResolutionResult()
                                                    .getRootComponent())
                                            .map(root -> ResolvedComponent.Project.class.cast(
                                                    ResolvedComponent.from(root.getId()))));
                            capture.getSourcePartition().set(row.partitionKey());
                            capture.getSnapshotTask().set(row.task());
                            capture.getReceipt()
                                    .set(project.getLayout().getBuildDirectory().file(receiptPath(row.partitionKey())));
                        });
        host.configure(check -> check.getInputs().file(task.flatMap(CollectArtifactOrigins::getReceipt)));
    }

    static Variant variant(ResolvedArtifactResult result) {
        var attributes = new TreeMap<String, String>();
        result.getAttributes().keySet().forEach(key -> {
            var value = Objects.requireNonNull(result.getAttributes().getAttribute(key));
            String spelling = switch (value) {
                case Named named -> named.getName();
                case Enum<?> declared -> declared.name();
                case Boolean flag -> flag.toString();
                case Number number -> number.toString();
                case String text -> text;
                default ->
                    throw new IllegalArgumentException("Unsupported resolved attribute type for " + key.getName());
            };
            attributes.put(key.getName(), spelling);
        });
        var capabilities = result.getCapabilities().stream()
                .map(capability -> new Capability(
                        capability.getGroup(), capability.getName(), Objects.toString(capability.getVersion(), "")))
                .sorted(Comparator.comparing(Capability::group)
                        .thenComparing(Capability::name)
                        .thenComparing(Capability::version))
                .toList();
        return new Variant(attributes, capabilities);
    }

    @TaskAction
    public void collect() throws IOException {
        var projects = new ArrayList<Selection<ResolvedComponent.Project>>();
        var modules = new ArrayList<Selection<ResolvedComponent.Module>>();
        var identities = new java.util.HashSet<String>();
        for (var artifact : getArtifacts().get()) {
            String name = artifact.getArtifactName().get();
            if (!identities.add(artifact.getIdentity() + "/" + name)) {
                throw new IllegalStateException("Ambiguous resolved artifact identity");
            }
            var file = artifact.getContent().getSingleFile().toPath();
            var variant = artifact.getVariant().get();
            var binary = inspect(file);
            switch (artifact.getOwner().get()) {
                case ResolvedComponent.Project owner ->
                    projects.add(new Selection<>(owner, variant, name, binary.fingerprint(), binary.classes()));
                case ResolvedComponent.Module owner ->
                    modules.add(new Selection<>(owner, variant, name, binary.fingerprint(), binary.classes()));
            }
        }
        GuardReportJson.write(
                getReceipt().get().getAsFile().toPath(),
                new Receipt(
                        getSnapshotTask().get(),
                        getSourcePartition().get(),
                        new SelectedArtifactOrigins(java.util.List.of(new SelectedArtifactOrigins.CompileClasspath(
                                getSourcePartition().get(), getConsumer().get(), projects, modules)))));
    }

    private record Binary(String fingerprint, Set<String> classes) {}

    private Binary inspect(Path file) throws IOException {
        if (Files.isDirectory(file)) {
            var contents = new TreeMap<String, String>();
            try (var paths = Files.walk(file)) {
                for (var entry : paths.filter(Files::isRegularFile).sorted().toList()) {
                    String name = file.relativize(entry).toString().replace(java.io.File.separatorChar, '/');
                    if (name.endsWith(".class")) {
                        try (var bytes = Files.newInputStream(entry)) {
                            var digest = sha256();
                            var stream = new java.security.DigestInputStream(bytes, digest);
                            stream.transferTo(java.io.OutputStream.nullOutputStream());
                            contents.put(name, HexFormat.of().formatHex(digest.digest()));
                        }
                    }
                }
            }
            return new Binary(GuardReportJson.fingerprint(contents), Set.copyOf(contents.keySet()));
        }
        var archive = getArchiveOwner().get().registerOutput(file, "resolved-compile-artifact");
        return new Binary(
                archive.fingerprint(),
                archive.archive().names().stream()
                        .filter(name -> name.endsWith(".class")
                                && archive.archive().fileSize(name).isPresent())
                        .collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
