package org.libprunus.buildguard.wiring;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.gradle.api.Project;
import org.gradle.api.artifacts.FileCollectionDependency;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.AbstractCompile;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.source.ResolvedComponent;
import org.libprunus.buildguard.source.ResolvedReferences.Variant;
import org.libprunus.buildguard.source.SourceSetRole;

final class PublicationClassInputs {
    private PublicationClassInputs() {}

    static void install(Project project, SourceSet source, TaskProvider<CheckPublicationContents> check) {
        check.configure(task -> {
            for (String name : List.of(source.getCompileJavaTaskName(), source.getCompileTaskName("groovy"))) {
                if (project.getTasks().getNames().contains(name))
                    task.getCompiledClasses()
                            .from(project.getTasks()
                                    .named(name, AbstractCompile.class)
                                    .flatMap(AbstractCompile::getDestinationDirectory));
            }
            classpath(project, source.getCompileClasspathConfigurationName(), task.getCompileSelection(), task);
            classpath(project, source.getRuntimeClasspathConfigurationName(), task.getRuntimeSelection(), task);
        });
    }

    static void classpath(
            Project project,
            String name,
            ListProperty<PublicationClassReferences.Artifact> selection,
            CheckPublicationContents task) {
        var incoming = project.getConfigurations().getByName(name).getIncoming().getArtifacts();
        var objects = project.getObjects();
        var dependencies = project.getDependencies();
        var gradleApi = (FileCollectionDependency) dependencies.gradleApi();
        var localGroovy = (FileCollectionDependency) dependencies.localGroovy();
        var platform = gradleApi.getFiles().plus(localGroovy.getFiles());
        String gradleVersion = project.getGradle().getGradleVersion();
        task.dependsOn(incoming.getArtifactFiles());
        selection.set(incoming.getResolvedArtifacts().map(results -> {
            var files = results.stream().collect(Collectors.toMap(ResolvedArtifactResult::getFile, result -> result));
            return incoming.getArtifactFiles().getFiles().stream()
                    .map(file -> {
                        var result = Objects.requireNonNull(files.get(file), "Missing selected artifact");
                        var id = result.getId().getComponentIdentifier();
                        ResolvedComponent owner;
                        String component;
                        if (id instanceof ModuleComponentIdentifier module) {
                            owner = ResolvedComponent.from(module);
                            component = module.getModule();
                        } else if (id instanceof ProjectComponentIdentifier selected) {
                            owner = ResolvedComponent.from(selected);
                            component = selected.getProjectName();
                        } else if (platform.contains(result.getFile())) {
                            owner = new ResolvedComponent.Module("org.gradle", "gradle-api", gradleVersion);
                            component = "gradle-api";
                        } else {
                            throw new IllegalStateException("Unknown classpath artifact owner: " + id.getDisplayName());
                        }
                        var variant = CollectArtifactOrigins.variant(result);
                        var role = result.getCapabilities().stream()
                                        .anyMatch(cap -> cap.getName().equals(component + "-test-fixtures"))
                                ? SourceSetRole.TEST_FIXTURES
                                : SourceSetRole.MAIN;
                        var artifact = objects.newInstance(PublicationClassReferences.Artifact.class);
                        artifact.getFile().from(result.getFile());
                        artifact.getVariant().set(new Variant(owner, GuardReportJson.fingerprint(variant), role));
                        return artifact;
                    })
                    .toList();
        }));
    }
}
