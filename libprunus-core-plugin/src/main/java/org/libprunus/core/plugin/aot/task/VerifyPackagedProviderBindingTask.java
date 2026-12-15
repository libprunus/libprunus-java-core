package org.libprunus.core.plugin.aot.task;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.inject.Inject;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;

@DisableCachingByDefault(because = "Validates packaged provider binding output")
public abstract class VerifyPackagedProviderBindingTask extends AotArchiveTask {

    private static final int MAX_SPI_ENTRY_BYTES = 1024 * 1024;
    private static final int MAX_SPI_LINE_LENGTH = 8192;
    private static final String MAX_SUFFIX = ", max=";
    private static final String BOOT_CLASSES_PREFIX = "BOOT-INF/classes/";

    private final Provider<String> providerBindingClass;

    @Inject
    public VerifyPackagedProviderBindingTask(Provider<String> providerBindingClass) {
        this.providerBindingClass = providerBindingClass;
    }

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getArchiveFile();

    @Input
    public abstract Property<String> getBindingId();

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeClasspath();

    @Input
    @org.gradle.api.tasks.Optional
    public final Provider<String> getProviderBindingClass() {
        return providerBindingClass;
    }

    @TaskAction
    public void verify() throws IOException {
        String archivePath = getArchiveFile().get().getAsFile().getAbsolutePath();
        String bindingId = getBindingId().get();
        BindingClassSelector.SelectionResult selected =
                BindingClassSelector.derive(bindingId, getProviderBindingClass().getOrNull());
        VerifyContext ctx = new VerifyContext(archivePath, bindingId, selected.bindingClassName());

        String selectedClassEntry = classEntry(selected.bindingClassName());

        var zipFile = archive(getArchiveFile().get().getAsFile());
        var descriptor = findEntry(zipFile, PrunusPluginConstants.MODULE_DESCRIPTOR_PATH);
        boolean bootClasses = PrunusPluginConstants.VERIFY_BOOT_JAR_PROVIDER_BINDING_TASK.equals(getName())
                || descriptor.orElse("").startsWith(BOOT_CLASSES_PREFIX);
        boolean packagedBinding = (bootClasses || descriptor.isPresent())
                ? zipFile.fileSize(inClassLayout(bootClasses, selectedClassEntry))
                        .isPresent()
                : findEntry(zipFile, selectedClassEntry).isPresent();
        boolean dependencyProvider = !packagedBinding
                && selected.explicit()
                && (descriptor
                                .filter(PrunusPluginConstants.MODULE_DESCRIPTOR_PATH::equals)
                                .isPresent()
                        || getName().equals(PrunusPluginConstants.VERIFY_JAR_PROVIDER_BINDING_TASK));
        if (!packagedBinding && !dependencyProvider) {
            throw ctx.failure("Packaged binding class must be present");
        }
        if (dependencyProvider) {
            var dependencies = LogConfigProviderScanner.scan(
                    this,
                    getRuntimeClasspath().getFiles(),
                    LogConfigProviderScanner.ScanRequest.forLogConfigBinding(selected.bindingClassName()));
            BindingClassConflictChecker.checkBindingClassPresent(
                            selected.bindingClassName(),
                            !dependencies.classSources().isEmpty())
                    .ifPresent(detail -> {
                        throw ctx.failure(detail);
                    });
        }
        String targetSpiEntry = findEntry(zipFile, PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH)
                .orElseThrow(() -> ctx.failure("Packaged SPI entry must be present"));

        List<String> providers = readProviders(zipFile, targetSpiEntry, ctx);
        if (providers.size() != 1) {
            throw ctx.failure("Packaged SPI provider list must contain exactly one entry but found "
                    + providers.size()
                    + ", providers="
                    + providers);
        }
        if (!selected.bindingClassName().equals(providers.get(0))) {
            throw ctx.failure("Packaged SPI provider must equal selected binding class but was "
                    + providers.get(0)
                    + ", providers="
                    + providers);
        }

        if (descriptor.isPresent()) {
            String descriptorPath = descriptor.orElseThrow();
            List<String> moduleProviders = bindingModuleProviders(zipFile, descriptorPath);
            boolean needsPackagedProvider = !dependencyProvider || !moduleProviders.isEmpty();
            if (needsPackagedProvider
                    && moduleProviders.stream()
                            .map(name -> inClassLayout(bootClasses, classEntry(name)))
                            .noneMatch(entry -> zipFile.fileSize(entry).isPresent())) {
                throw ctx.failure("Packaged module descriptor must declare a provider belonging to the module for "
                        + PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN + " in " + descriptorPath);
            }
        }

        getLogger()
                .lifecycle(
                        "Packaged provider binding verified: archive={}, bindingId={}, selectedBinding={}, explicitOverride={}, spiProvider={}",
                        archivePath,
                        bindingId,
                        selected.bindingClassName(),
                        selected.explicit(),
                        providers.get(0));
    }

    private static Optional<String> findEntry(ArchiveFormatViews.Archive archive, String name) {
        if (archive.fileSize(name).isPresent()) {
            return Optional.of(name);
        }
        String boot = BOOT_CLASSES_PREFIX + name;
        return archive.fileSize(boot).isPresent() ? Optional.of(boot) : Optional.empty();
    }

    private static String inClassLayout(boolean bootClasses, String entry) {
        return bootClasses ? BOOT_CLASSES_PREFIX + entry : entry;
    }

    private static String classEntry(String binaryName) {
        return binaryName.replace('.', '/') + ".class";
    }

    private static List<String> readProviders(ArchiveFormatViews.Archive archive, String entry, VerifyContext ctx)
            throws IOException {
        long entrySize = archive.fileSize(entry).orElseThrow();
        if (entrySize > MAX_SPI_ENTRY_BYTES) {
            throw ctx.failure("Packaged SPI entry is too large: entry="
                    + entry
                    + ", size="
                    + entrySize
                    + MAX_SUFFIX
                    + MAX_SPI_ENTRY_BYTES);
        }

        List<String> providers = new ArrayList<>();
        try (var reader = new BufferedReader(new StringReader(StandardCharsets.UTF_8
                .newDecoder()
                .decode(archive.read(entry, MAX_SPI_ENTRY_BYTES))
                .toString()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() > MAX_SPI_LINE_LENGTH) {
                    throw ctx.failure("Packaged SPI entry line is too long: entry="
                            + entry
                            + ", lineLength="
                            + line.length()
                            + MAX_SUFFIX
                            + MAX_SPI_LINE_LENGTH);
                }
                int commentIndex = line.indexOf('#');
                if (commentIndex >= 0) {
                    line = line.substring(0, commentIndex);
                }
                String normalized = line.trim();
                if (!normalized.isEmpty()) {
                    providers.add(normalized);
                }
            }
        } catch (ArchiveFormatViews.EntryLimitExceeded _) {
            throw ctx.failure("Packaged SPI entry exceeded max bytes while reading: entry="
                    + entry
                    + MAX_SUFFIX
                    + MAX_SPI_ENTRY_BYTES);
        }
        return providers;
    }

    private record VerifyContext(String archivePath, String bindingId, String selectedBinding) {

        private GradleException failure(String detail) {
            return new GradleException("Packaged provider binding verification failed: archive="
                    + archivePath
                    + ", bindingId="
                    + bindingId
                    + ", selectedBinding="
                    + selectedBinding
                    + ", detail="
                    + detail);
        }
    }
}
