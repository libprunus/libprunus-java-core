package org.libprunus.buildlogic;

import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.VersionCatalogsExtension;

public final class BuildLogicPlugin implements Plugin<Project> {

    @Override
    public void apply(Project project) {
        var libs = project.getExtensions()
                .getByType(VersionCatalogsExtension.class)
                .find("libs")
                .orElseThrow(() -> new GradleException("Build logic requires the version catalog 'libs'"));

        new JavaBuildLogic(project, libs).apply();
    }

}
