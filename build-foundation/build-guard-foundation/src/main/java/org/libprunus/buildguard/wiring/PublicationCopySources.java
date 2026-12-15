package org.libprunus.buildguard.wiring;

import java.io.File;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.gradle.api.Action;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.FileCopyDetails;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;
import org.gradle.api.tasks.AbstractCopyTask;
import org.libprunus.buildguard.report.GuardReportJson;

public abstract class PublicationCopySources implements BuildService<BuildServiceParameters.None> {
    public record Receipt(String task, Map<String, String> sources) {}

    private final Map<String, Map<String, String>> copies = new HashMap<>();

    private synchronized void start(String task) {
        copies.put(task, new TreeMap<>());
    }

    private synchronized void copied(String task, String entry, String source) {
        if (Objects.requireNonNull(copies.get(task)).putIfAbsent(entry, source) != null) {
            throw new IllegalStateException("Ambiguous publication entry: " + entry);
        }
    }

    private synchronized Receipt finish(String task) {
        return new Receipt(task, Map.copyOf(Objects.requireNonNull(copies.remove(task))));
    }

    static Provider<RegularFile> track(Project project, AbstractCopyTask task) {
        var service = project.getGradle()
                .getSharedServices()
                .registerIfAbsent("publicationCopySources", PublicationCopySources.class, ignored -> {});
        var root = project.getProjectDir();
        var receipt =
                project.getLayout().getBuildDirectory().file("build-guards/publication/" + task.getName() + ".json");
        var identity = task.getPath();
        task.usesService(service);
        task.getOutputs().file(receipt);
        task.doFirst(new Action<Task>() {
            @Override
            public void execute(Task ignored) {
                service.get().start(identity);
            }
        });
        task.getRootSpec().eachFile(new Action<FileCopyDetails>() {
            @Override
            public void execute(FileCopyDetails file) {
                Path source = file.getFile().toPath().toAbsolutePath().normalize();
                if (!source.startsWith(root.toPath()))
                    throw new IllegalStateException("Unowned publication source: " + file.getPath());
                service.get()
                        .copied(
                                identity,
                                file.getPath(),
                                root.toPath().relativize(source).toString().replace(File.separatorChar, '/'));
            }
        });
        task.doLast(new Action<Task>() {
            @Override
            public void execute(Task ignored) {
                GuardReportJson.write(
                        receipt.get().getAsFile().toPath(), service.get().finish(identity));
            }
        });
        return receipt;
    }
}
