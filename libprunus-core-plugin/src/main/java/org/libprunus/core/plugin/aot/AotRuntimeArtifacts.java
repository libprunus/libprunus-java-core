package org.libprunus.core.plugin.aot;

import org.gradle.api.Project;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.file.FileCollection;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.SourceSet;

final class AotRuntimeArtifacts {
    private AotRuntimeArtifacts() {}

    static FileCollection select(Project project, SourceSet sourceSet) {
        var runtimeArtifacts = project.getConfigurations()
                .getByName(sourceSet.getRuntimeClasspathConfigurationName())
                .getIncoming();
        String projectPath = project.getBuildTreePath();
        Spec<ComponentIdentifier> siblingProjects = component -> component instanceof ProjectComponentIdentifier sibling
                && !projectPath.equals(sibling.getBuildTreePath());
        var objects = project.getObjects();
        return project.files(
                AotSnapshot.siblingRuntimeArtifacts(
                        runtimeArtifacts,
                        siblingProjects,
                        objects.named(LibraryElements.class, LibraryElements.CLASSES)),
                AotSnapshot.siblingRuntimeArtifacts(
                        runtimeArtifacts,
                        siblingProjects,
                        objects.named(LibraryElements.class, LibraryElements.RESOURCES)),
                runtimeArtifacts
                        .artifactView(view ->
                                view.componentFilter(component -> !(component instanceof ProjectComponentIdentifier)))
                        .getFiles()
                        .minus(sourceSet.getOutput()));
    }
}
