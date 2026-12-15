package org.libprunus.core.plugin.aot;

import java.util.Objects;
import net.bytebuddy.build.gradle.ByteBuddyTask;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ResolvableDependencies;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.provider.Provider;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.compile.JavaCompile;
import org.libprunus.core.plugin.aot.task.AbstractAotActionTask;

final class AotSnapshot {
    private static final String SNAPSHOT = "prunusPreWeaveMain";

    private AotSnapshot() {}

    static Provider<Directory> compilerOutput(Project project, SourceSet sourceSet) {
        return project.getTasks()
                .named(sourceSet.getCompileJavaTaskName(), JavaCompile.class)
                .flatMap(JavaCompile::getDestinationDirectory);
    }

    static FileCollection siblingRuntimeArtifacts(
            ResolvableDependencies runtimeArtifacts,
            Spec<ComponentIdentifier> siblingProjects,
            LibraryElements libraryElements) {
        return runtimeArtifacts
                .artifactView(view -> {
                    view.componentFilter(siblingProjects);
                    view.attributes(attributes -> {
                        attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, libraryElements);
                    });
                })
                .getFiles();
    }

    static void bind(Project project) {
        var extensions = project.getExtensions().getExtraProperties();
        if (!extensions.has(SNAPSHOT)) {
            return;
        }
        @SuppressWarnings("unchecked")
        var source = Objects.requireNonNull(
                (Provider<Directory>) extensions.get(SNAPSHOT), "A registered pre-weave snapshot must have a provider");
        project.getTasks()
                .withType(ByteBuddyTask.class)
                .named(name -> name.equals(AotConfigurer.MAIN_BYTE_BUDDY_TASK_NAME))
                .configureEach(task -> task.getSource().set(source));
        project.getTasks()
                .withType(AbstractAotActionTask.class)
                .configureEach(task -> task.getMainClassesDirs().setFrom(source));
    }
}
