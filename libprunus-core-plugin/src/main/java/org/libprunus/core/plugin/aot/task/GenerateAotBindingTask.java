package org.libprunus.core.plugin.aot.task;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;
import org.libprunus.core.plugin.aot.io.AtomicFileWriter;
import org.libprunus.core.plugin.aot.log.BindingClassGenerator;
import org.libprunus.core.plugin.aot.log.FinalRegistryAggregator;

@CacheableTask
public abstract class GenerateAotBindingTask extends AbstractAotActionTask {

    private final Provider<String> providerBindingClass;

    @Inject
    public GenerateAotBindingTask(Provider<String> providerBindingClass) {
        this.providerBindingClass = providerBindingClass;
    }

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeClasspath();

    @Input
    public abstract Property<String> getBindingId();

    @Input
    @Optional
    public final Provider<String> getProviderBindingClass() {
        return providerBindingClass;
    }

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        String bindingId = getBindingId().get();
        BindingClassSelector.SelectionResult selected =
                BindingClassSelector.derive(bindingId, getProviderBindingClass().getOrNull());

        Path outputDir = getOutputDirectory().get().getAsFile().toPath();

        if (!selected.explicit()) {
            Set<File> runtimeClasspath = getRuntimeClasspath().getFiles();
            boolean generated = executeWithAotContext(runtimeClasspath, (registryClassName, locator) -> {
                FinalRegistryAggregator.AggregatedRegistryResult result =
                        new FinalRegistryAggregator().aggregate(registryClassName, locator, runtimeClasspath);
                new BindingClassGenerator()
                        .generate(
                                selected.bindingClassName(),
                                outputDir,
                                getTargetCompatibility().get(),
                                result.maxMessageLength(),
                                result.mergedWhitelist());
            });
            if (!generated) {
                return;
            }
        }

        Path serviceFile = writeServiceProviderFile(outputDir, selected.bindingClassName());
        List<Path> generatedFiles = selected.explicit()
                ? List.of(serviceFile)
                : List.of(
                        serviceFile,
                        outputDir.resolve(selected.bindingClassName().replace('.', '/') + ".class"));
        deleteUnproducedOutputs(outputDir, generatedFiles);
    }

    private static Path writeServiceProviderFile(Path outputDir, String bindingClassName) throws IOException {
        Path serviceFile = outputDir.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH);
        AtomicFileWriter.writeIfChanged(serviceFile, bindingClassName + "\n", StandardCharsets.UTF_8);
        return serviceFile;
    }

    private static void deleteUnproducedOutputs(Path outputDir, List<Path> generatedFiles) throws IOException {
        List<Path> unproducedOutputs;
        try (var paths = Files.walk(outputDir)) {
            unproducedOutputs = paths.filter(
                            candidate -> generatedFiles.stream().noneMatch(file -> file.startsWith(candidate)))
                    .sorted(Comparator.comparingInt(Path::getNameCount).reversed())
                    .toList();
        }
        for (Path output : unproducedOutputs) {
            Files.delete(output);
        }
    }
}
