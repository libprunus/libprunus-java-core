package org.libprunus.buildlogic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.TreeMap;

import org.gradle.api.DefaultTask;
import org.gradle.api.Project;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.work.DisableCachingByDefault;
import org.libprunus.buildguard.wiring.ModuleGuardHost;

@DisableCachingByDefault(because = "This local merge only copies already produced module reports")
public abstract class AggregateBuildGuardReceipts extends DefaultTask {
    public interface Receipt {
        @InputFile
        @PathSensitive(PathSensitivity.NONE)
        RegularFileProperty getFile();
    }

    @Nested
    public abstract MapProperty<String, Receipt> getReceipts();

    @OutputFile
    public abstract RegularFileProperty getReport();

    public static TaskProvider<AggregateBuildGuardReceipts> register(Project root) {
        var report = root.getLayout().getBuildDirectory().file("build-guards/settlement/modules.json");
        var aggregate = root.getTasks().register(
                "aggregateBuildGuardReceipts", AggregateBuildGuardReceipts.class, task -> {
                    task.setGroup("verification");
                    task.getReceipts().empty();
                    task.getReport().set(report);
                });
        root.getGradle().projectsEvaluated(ignored -> {
            for (var module : root.getSubprojects()) {
                var tasks = module.getTasks();
                if (!tasks.getNames().contains("settleBuildGuardRules")) {
                    continue;
                }
                var settle = tasks.named("settleBuildGuardRules", ModuleGuardHost.class);
                var verify = tasks.named("verifyBuildGuards");
                var receipt = root.getObjects().newInstance(Receipt.class);
                receipt.getFile().set(settle.flatMap(ModuleGuardHost::getDispatchReport));
                var path = module.getPath();
                aggregate.configure(task -> {
                    task.dependsOn(verify);
                    task.getReceipts().put(path, receipt);
                });
            }
        });
        return aggregate;
    }

    @TaskAction
    public void aggregate() throws IOException {
        var output = getReport().get().getAsFile().toPath();
        var directory = Files.createDirectories(output.getParent());
        var pending = Files.createTempFile(directory, ".modules-", ".json");
        try {
            try (var stream = Files.newOutputStream(pending)) {
                stream.write('[');
                boolean first = true;
                for (var receipt : new TreeMap<>(getReceipts().get()).values()) {
                    if (!first) {
                        stream.write(',');
                    }
                    Files.copy(receipt.getFile().get().getAsFile().toPath(), stream);
                    first = false;
                }
                stream.write(']');
            }
            Files.move(pending, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
