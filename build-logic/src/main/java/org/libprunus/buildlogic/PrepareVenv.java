package org.libprunus.buildlogic;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.Task;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "The venv embeds the absolute path it was created at")
public abstract class PrepareVenv extends DefaultTask {

    private static final String PYTHON = "python3";

    public PrepareVenv() {
        onlyIf(PrepareVenv::shouldRun);
    }

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getRequirements();

    @OutputDirectory
    public abstract DirectoryProperty getVenvDirectory();

    @Input
    @Optional
    public abstract Property<String> getInterpreter();

    @Internal
    public abstract Property<Boolean> getOffline();

    @Inject
    protected abstract ExecOperations getExecOperations();

    @TaskAction
    public void prepare() {
        Path venv = getVenvDirectory().get().getAsFile().toPath();
        String interpreter = getInterpreter().get();
        String venvPython = venv.resolve("bin/python").toString();
        getExecOperations().exec(spec -> spec.commandLine(interpreter, "-m", "venv", "--clear", venv.toString()));
        getExecOperations()
                .exec(spec -> spec.commandLine(
                        venvPython,
                        "-m",
                        "pip",
                        "install",
                        "--disable-pip-version-check",
                        "--require-hashes",
                        "--no-deps",
                        "--requirement",
                        getRequirements().get().getAsFile().toString()));
    }

    static String resolveInterpreter(String path) {
        return Arrays.stream(path.split(File.pathSeparator))
                .filter(directory -> !directory.isEmpty())
                .map(directory -> Path.of(directory, PYTHON))
                .filter(Files::isExecutable)
                .findFirst()
                .map(PrepareVenv::realPath)
                .orElse(null);
    }

    private static String realPath(Path executable) {
        try {
            return executable.toRealPath().toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean shouldRun(Task task) {
        var prepareVenv = (PrepareVenv) task;
        if (prepareVenv.getOffline().get()) {
            task.getLogger().lifecycle("Skipping {}: Gradle runs with --offline", task.getPath());
            return false;
        }
        if (!prepareVenv.getInterpreter().isPresent()) {
            task.getLogger().lifecycle("Skipping {}: {} is not on the PATH", task.getPath(), PYTHON);
            return false;
        }
        return true;
    }
}
