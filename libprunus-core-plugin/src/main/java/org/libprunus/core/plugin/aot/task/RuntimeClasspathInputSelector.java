package org.libprunus.core.plugin.aot.task;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;

final class RuntimeClasspathInputSelector {

    private RuntimeClasspathInputSelector() {
        throw new UnsupportedOperationException();
    }

    public static List<File> selectWhitelistCacheInputs(Set<File> runtimeClasspathEntries) {
        Objects.requireNonNull(runtimeClasspathEntries, "runtimeClasspathEntries");
        return runtimeClasspathEntries.stream()
                .filter(RuntimeClasspathInputSelector::isWhitelistClasspathRoot)
                .map(RuntimeClasspathInputSelector::normalizedAbsoluteFile)
                .sorted(Comparator.comparing(File::getAbsolutePath))
                .toList();
    }

    public static List<File> selectResolveCacheInputs(Set<File> runtimeClasspathEntries, String selectedBindingClass) {
        Objects.requireNonNull(runtimeClasspathEntries, "runtimeClasspathEntries");
        Objects.requireNonNull(selectedBindingClass, "selectedBindingClass");
        String bindingClassPath = selectedBindingClass.replace('.', '/') + ".class";
        return runtimeClasspathEntries.stream()
                .filter(entry -> isResolveRelevantClasspathRootForCacheInput(entry, bindingClassPath))
                .map(RuntimeClasspathInputSelector::normalizedAbsoluteFile)
                .sorted(Comparator.comparing(File::getAbsolutePath))
                .toList();
    }

    private static boolean isWhitelistClasspathRoot(File entry) {
        if (!entry.exists()) {
            return false;
        }
        if (entry.isDirectory()) {
            Path whitelist = entry.toPath().resolve(PrunusPluginConstants.WHITELIST_RESOURCE_PATH);
            return Files.exists(whitelist);
        }
        return entry.isFile() && entry.getName().endsWith(".jar");
    }

    private static boolean isResolveRelevantClasspathRootForCacheInput(File entry, String bindingClassPath) {
        if (!entry.exists()) {
            return false;
        }
        if (entry.isDirectory()) {
            return directoryMatches(entry, bindingClassPath);
        }
        return entry.isFile() && entry.getName().endsWith(".jar");
    }

    private static boolean directoryMatches(File entry, String bindingClassPath) {
        Path root = entry.toPath();
        if (Files.exists(root.resolve(bindingClassPath))) {
            return true;
        }
        return Files.exists(root.resolve(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH));
    }

    private static File normalizedAbsoluteFile(File file) {
        return file.toPath().normalize().toAbsolutePath().toFile();
    }
}
