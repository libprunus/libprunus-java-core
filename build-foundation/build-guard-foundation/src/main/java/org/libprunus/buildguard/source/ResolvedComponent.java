package org.libprunus.buildguard.source;

import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;

public sealed interface ResolvedComponent {
    record Project(String buildPath, String projectPath) implements ResolvedComponent {}

    record Module(String group, String module, String version) implements ResolvedComponent {}

    static ResolvedComponent from(ComponentIdentifier owner) {
        return switch (owner) {
            case ProjectComponentIdentifier project ->
                new Project(project.getBuild().getBuildPath(), project.getProjectPath());
            case ModuleComponentIdentifier module ->
                new Module(module.getGroup(), module.getModule(), module.getVersion());
            default -> throw new IllegalArgumentException("Unresolved component ownership");
        };
    }
}
