package org.libprunus.buildlogic;

import org.gradle.api.Plugin;
import org.gradle.api.Project;

public final class PythonTestEnvironmentPlugin implements Plugin<Project> {

    @Override
    public void apply(Project project) {
        var prepareVenv = project.getTasks().register("prepareVenv", PrepareVenv.class, task -> {
            task.getRequirements().set(project.getLayout().getProjectDirectory().file("requirements.txt"));
            task.getVenvDirectory().set(project.getLayout().getBuildDirectory().dir("venv"));
            task.getInterpreter()
                    .set(project.getProviders().environmentVariable("PATH").map(PrepareVenv::resolveInterpreter));
            task.getOffline().set(project.getGradle().getStartParameter().isOffline());
        });

        project.getConfigurations().consumable("pythonTestVenvElements", configuration -> {
            configuration.getAttributes().attribute(PythonEnvironment.ATTRIBUTE, PythonEnvironment.TEST_VENV);
            configuration.getOutgoing().artifact(prepareVenv.flatMap(PrepareVenv::getVenvDirectory));
        });
    }
}
