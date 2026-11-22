package org.libprunus.buildlogic;

import java.util.List;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ResolvableConfiguration;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.testing.Test;
import org.gradle.process.CommandLineArgumentProvider;

public final class PythonTestPlugin implements Plugin<Project> {

    private static final String VENV_DEPENDENCIES = "pythonTestVenvDependencies";
    private static final String VENV = "pythonTestVenv";
    private static final String PYTHON_EXECUTABLE = "bin/python";
    private static final String PYTHON_PROPERTY = "libprunus.python";

    @Override
    public void apply(Project project) {
        var configurations = project.getConfigurations();
        var venvDependencies = configurations.dependencyScope(VENV_DEPENDENCIES);
        var venv = configurations.resolvable(VENV, configuration -> {
            configuration.extendsFrom(venvDependencies.get());
            configuration.getAttributes().attribute(PythonEnvironment.ATTRIBUTE, PythonEnvironment.TEST_VENV);
        });
        var dependencies = project.getDependencies();
        dependencies.add(VENV_DEPENDENCIES, dependencies.project(PythonEnvironment.PROJECT_PATH));

        Provider<String> pythonExecutable = venv.map(PythonTestPlugin::pythonExecutable);
        project.getTasks().withType(Test.class).configureEach(test -> {
            test.getInputs()
                    .files(venv)
                    .withPropertyName(VENV)
                    .withPathSensitivity(PathSensitivity.RELATIVE);
            test.getJvmArgumentProviders().add(new PythonExecutableArgument(pythonExecutable));
            // A bytecode cache written into the venv by a test run would change the venv input of the next run.
            test.environment("PYTHONDONTWRITEBYTECODE", "1");
        });
    }

    private static String pythonExecutable(ResolvableConfiguration venv) {
        return venv.getSingleFile().toPath().resolve(PYTHON_EXECUTABLE).toString();
    }

    private static final class PythonExecutableArgument implements CommandLineArgumentProvider {

        private final Provider<String> executable;

        PythonExecutableArgument(Provider<String> executable) {
            this.executable = executable;
        }

        // The venv directory is already a RELATIVE input of the test task and covers the executable.
        @Internal
        public Provider<String> getExecutable() {
            return executable;
        }

        @Override
        public Iterable<String> asArguments() {
            return List.of("-D" + PYTHON_PROPERTY + "=" + executable.get());
        }
    }
}
