package org.libprunus.core.plugin.aot.task;

import java.io.File;
import java.util.List;
import javax.inject.Inject;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Streams provider conflict diagnostics only")
public abstract class ResolveLogConfigProviderConflictTask extends AotArchiveTask {

    private final Provider<String> providerBindingClass;

    @Inject
    public ResolveLogConfigProviderConflictTask(Provider<String> providerBindingClass) {
        this.providerBindingClass = providerBindingClass;
    }

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeClasspath();

    @Internal
    public List<File> getRuntimeClasspathCacheInputs() {
        BindingClassSelector.SelectionResult selected = BindingClassSelector.derive(
                getBindingId().get(), getProviderBindingClass().getOrNull());
        return RuntimeClasspathInputSelector.selectResolveCacheInputs(
                getRuntimeClasspath().getFiles(), selected.bindingClassName());
    }

    @Input
    public abstract Property<String> getBindingId();

    @Input
    @Optional
    public final Provider<String> getProviderBindingClass() {
        return providerBindingClass;
    }

    @TaskAction
    public void resolve() {
        BindingClassSelector.SelectionResult selected = BindingClassSelector.derive(
                getBindingId().get(), getProviderBindingClass().getOrNull());

        LogConfigProviderScanner.ScannerResult scanResult = LogConfigProviderScanner.scan(
                this,
                getRuntimeClasspath().getFiles(),
                LogConfigProviderScanner.ScanRequest.forLogConfigBinding(selected.bindingClassName()));

        List<String> providerSources = scanResult.providerSources();
        BindingClassConflictChecker.checkSpiDescriptorUniqueness(providerSources)
                .ifPresent(msg -> getLogger().warn("{}", msg));

        List<String> bindingClassSources = scanResult.classSources();

        if (selected.explicit()) {
            BindingClassConflictChecker.checkBindingClassPresent(
                            selected.bindingClassName(), !bindingClassSources.isEmpty())
                    .ifPresent(msg -> {
                        throw new GradleException(msg);
                    });
            getLogger().warn("Binding class is explicitly overridden by property: {}", selected.bindingClassName());
        }

        BindingClassConflictChecker.checkBindingClassUniqueness(selected.bindingClassName(), bindingClassSources)
                .ifPresent(msg -> {
                    throw new GradleException(msg);
                });

        getLogger()
                .lifecycle(
                        "Provider conflict check: selectedBindingClass={}, explicitOverride={}, classpathEntries={} ",
                        selected.bindingClassName(),
                        selected.explicit(),
                        scanResult.matchingEntries());
    }
}
