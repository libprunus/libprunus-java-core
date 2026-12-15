package org.libprunus.buildguard.wiring;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.result.ResolvedComponentResult;
import org.gradle.api.artifacts.result.ResolvedDependencyResult;
import org.gradle.api.artifacts.result.UnresolvedDependencyResult;
import org.gradle.api.file.Directory;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.publish.maven.tasks.AbstractPublishToMaven;
import org.gradle.api.publish.maven.tasks.GenerateMavenPom;
import org.gradle.api.publish.tasks.GenerateModuleMetadata;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.language.jvm.tasks.ProcessResources;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.buildguard.report.PublicationSettlement;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.table.ModuleTableBindings;

final class PublicationInputs {

    private PublicationInputs() {}

    static String relative(Directory directory, File file) {
        Path root = directory.getAsFile().toPath();
        String name = root.relativize(file.toPath().toAbsolutePath()).toString().replace(File.separatorChar, '/');
        ModuleTableBindings.managed(root, name);
        return name;
    }

    static void install(Project project, List<String> enabled, TaskProvider<ModuleGuardHost> host) {
        var rules =
                enabled.stream().filter(PublicationSettlement.RULES::contains).toList();
        var publishing = project.getExtensions().findByType(PublishingExtension.class);
        if (rules.isEmpty() || publishing == null) return;
        var directory = project.getLayout().getProjectDirectory();
        var task = project.getTasks().register(CheckPublicationContents.TASK, CheckPublicationContents.class, check -> {
            check.getRoot().set(directory);
            check.getModule().set(project.getPath());
            check.getBuildPath().set(project.getGradle().getBuildPath());
            check.getRules().set(rules);
            check.getOutputs().upToDateWhen(ignored -> false);
            check.getReceipt().set(project.getLayout().getBuildDirectory().file(CheckPublicationContents.RECEIPT));
            check.getInputs().file(directory.file(ModuleTableBindings.MODULE_FILE));
            var archives = ArchiveFormatViews.owner(project);
            check.usesService(archives);
            check.getArchives().set(archives);
        });
        var tracked = new HashMap<Task, Provider<RegularFile>>();
        var sources = project.getExtensions().getByType(SourceSetContainer.class);
        sources.forEach(source -> {
            var origin = switch (source.getName()) {
                case "main" -> Origin.PRODUCTION;
                case "testFixtures" -> Origin.FIXTURE;
                default -> Origin.TEST;
            };
            task.configure(check -> {
                for (var root : source.getAllSource().getSrcDirs())
                    check.getRoots().put(relative(directory, root), origin.name());
                for (var root : source.getResources().getSrcDirs())
                    check.getResourceRoots().put(relative(directory, root), origin.name());
                for (var root : source.getOutput().getClassesDirs())
                    check.getRoots().put(relative(directory, root), origin.name());
                check.getInputs().files(source.getAllSource());
                if (rules.contains(PublicationSettlement.DATA_RULE))
                    check.getJavaSources()
                            .from(source.getAllSource().matching(pattern -> pattern.include("**/*.java")));
            });
        });
        var main = sources.getByName("main");
        if (rules.contains(PublicationSettlement.FIXTURE_RULE)) PublicationClassInputs.install(project, main, task);
        var resources = (ProcessResources) project.getTasks().getByName(main.getProcessResourcesTaskName());
        var resourceReceipt = PublicationCopySources.track(project, resources);
        task.configure(check -> {
            check.dependsOn(resources);
            check.getProcessedResources().set(relative(directory, resources.getDestinationDir()));
            check.getResourceReceipt().set(resourceReceipt);
            check.getResourceTask().set(resources.getPath());
        });
        for (var generator : resources.getTaskDependencies().getDependencies(resources)) {
            if (!(generator instanceof org.gradle.api.tasks.WriteProperties)
                    && !(generator instanceof org.gradle.plugin.devel.tasks.GeneratePluginDescriptors)) continue;
            task.configure(check -> {
                for (var output : generator.getOutputs().getFiles())
                    check.getRoots().put(relative(directory, output), Origin.GENERATED.name());
            });
        }
        var fixtures = sources.findByName("testFixtures");
        var fixturesJar = fixtures == null ? null : project.getTasks().findByName(fixtures.getJarTaskName());
        var publications = publishing.getPublications().withType(MavenPublication.class);
        publications.all(publication -> {
            String name = publication.getName();
            String title = Character.toUpperCase(name.charAt(0)) + name.substring(1) + "Publication";
            var pom = project.getTasks().named("generatePomFileFor" + title, GenerateMavenPom.class);
            var metadata = project.getTasks().named("generateMetadataFileFor" + title, GenerateModuleMetadata.class);
            task.configure(check -> {
                check.dependsOn(pom, metadata);
                check.getPoms()
                        .put(
                                name,
                                pom.flatMap(GenerateMavenPom::getDestinationFile)
                                        .map(file -> relative(directory, file.getAsFile())));
                check.getMetadata()
                        .put(
                                name,
                                metadata.flatMap(GenerateModuleMetadata::getOutputFile)
                                        .map(file -> relative(directory, file.getAsFile())));
            });
            publication.getArtifacts().all(artifact -> {
                var producers = artifact.getBuildDependencies().getDependencies(null);
                if (producers.size() != 1 || !(producers.iterator().next() instanceof Jar jar)) {
                    throw new IllegalArgumentException(
                            "Unregistered JVM publication artifact producer: " + artifact.getFile());
                }
                var receipt = tracked.computeIfAbsent(jar, ignored -> PublicationCopySources.track(project, jar));
                task.configure(check -> {
                    check.dependsOn(jar);
                    String path = relative(directory, artifact.getFile());
                    check.getInputs().file(artifact.getFile());
                    check.getInputs().file(receipt);
                    check.getCopies().put(path, receipt.map(file -> relative(directory, file.getAsFile())));
                    check.getOwners().put(path, jar.getPath());
                    if (fixturesJar != null && jar.getPath().equals(fixturesJar.getPath())) {
                        check.getFixtureArtifacts().put(path, jar.getPath());
                        if (rules.contains(PublicationSettlement.FIXTURE_RULE))
                            PublicationClassInputs.classpath(
                                    project,
                                    Objects.requireNonNull(fixtures).getRuntimeClasspathConfigurationName(),
                                    check.getFixtureRuntimeSelection(),
                                    check);
                    }
                    check.getRoots().put(relative(directory, jar.getTemporaryDir()), Origin.GENERATED.name());
                    for (var producer : jar.getTaskDependencies().getDependencies(jar)) {
                        if (producer instanceof Javadoc javadoc) {
                            check.getRoots()
                                    .put(
                                            relative(directory, Objects.requireNonNull(javadoc.getDestinationDir())),
                                            Origin.GENERATED.name());
                        }
                    }
                });
            });
        });
        var runtime = project.getConfigurations()
                .getByName(main.getRuntimeClasspathConfigurationName())
                .getIncoming();
        task.configure(check -> {
            check.dependsOn(runtime.getArtifacts().getArtifactFiles());
            check.getRuntimeComponents()
                    .set(runtime.getResolutionResult().getRootComponent().map(root -> {
                        var seen = new TreeSet<String>();
                        var pending = new ArrayDeque<ResolvedComponentResult>();
                        pending.add(root);
                        while (!pending.isEmpty()) {
                            for (var dependency : pending.remove().getDependencies()) {
                                if (dependency instanceof UnresolvedDependencyResult)
                                    throw new IllegalStateException("Unresolved publication runtime");
                                var component = ((ResolvedDependencyResult) dependency).getSelected();
                                var coordinate = Objects.requireNonNull(component.getModuleVersion())
                                        .toString();
                                if (!component.getId().equals(root.getId()) && seen.add(coordinate))
                                    pending.add(component);
                            }
                        }
                        return seen;
                    }));
        });
        host.configure(check -> check.getPublicationReceipt().set(task.flatMap(CheckPublicationContents::getReceipt)));
        project.getTasks().withType(AbstractPublishToMaven.class).configureEach(publish -> publish.dependsOn(task));
    }
}
