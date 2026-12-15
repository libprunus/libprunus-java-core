package org.libprunus.core.plugin.aot.task;

import java.io.File;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.util.List;
import org.gradle.api.DefaultTask;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;

abstract class AotArchiveTask extends DefaultTask {

    private static final int MAX_MODULE_DESCRIPTOR_BYTES = 1024 * 1024;

    protected AotArchiveTask() {
        var owner = ArchiveFormatViews.owner(getProject());
        usesService(owner);
        getArchiveOwner().set(owner);
    }

    @Internal
    public abstract Property<ArchiveFormatViews.Owner> getArchiveOwner();

    final ArchiveFormatViews.Archive archive(File file) throws IOException {
        var registered = getArchiveOwner().get().registerOutput(file.toPath(), getPath());
        getLogger().info("Archive input {} {} {}", registered.role(), registered.source(), registered.fingerprint());
        return registered.archive();
    }

    static List<String> bindingModuleProviders(ArchiveFormatViews.Archive archive, String descriptorPath)
            throws IOException {
        return ModuleDescriptor.read(archive.read(descriptorPath, MAX_MODULE_DESCRIPTOR_BYTES)).provides().stream()
                .filter(provides -> PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN.equals(provides.service()))
                .findFirst()
                .map(ModuleDescriptor.Provides::providers)
                .orElseGet(List::of);
    }
}
