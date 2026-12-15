package org.libprunus.core.plugin.aot.task;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;

final class LogConfigProviderScanner {

    private LogConfigProviderScanner() {
        throw new UnsupportedOperationException();
    }

    public static ScannerResult scan(AotArchiveTask task, Set<File> classpathEntries, ScanRequest request) {
        Objects.requireNonNull(classpathEntries, "classpathEntries");
        Objects.requireNonNull(request, "request");

        String spiPath = request.spiServiceName() == null
                ? null
                : PrunusPluginConstants.SPI_SERVICES_DIR + "/" + request.spiServiceName();
        String classPath = request.binaryClassName() == null
                ? null
                : request.binaryClassName().replace('.', '/') + ".class";

        List<String> providerSources = new ArrayList<>();
        List<String> classSources = new ArrayList<>();

        List<File> sortedEntries = PortablePathOrder.sortByPortableTailPath(
                classpathEntries.stream().toList());

        int matchingEntries = 0;
        for (File entry : sortedEntries) {
            ScanHit hit = scanEntry(task, entry, spiPath, classPath);
            if (hit.providerSource() || hit.classSource()) {
                matchingEntries++;
            }
            if (hit.providerSource()) {
                providerSources.add(entry.getAbsolutePath());
            }
            if (hit.classSource()) {
                classSources.add(entry.getAbsolutePath());
            }
        }

        return new ScannerResult(providerSources, classSources, matchingEntries);
    }

    private static ScanHit scanEntry(
            AotArchiveTask task, File entry, @Nullable String spiPath, @Nullable String classPath) {
        if (!entry.exists()) {
            return ScanHit.NONE;
        }
        if (entry.isDirectory()) {
            return scanDirectory(entry, spiPath, classPath);
        }
        if (entry.isFile() && entry.getName().endsWith(".jar")) {
            return scanJar(task, entry, spiPath, classPath);
        }
        return ScanHit.NONE;
    }

    private static ScanHit scanDirectory(File entry, @Nullable String spiPath, @Nullable String classPath) {
        boolean providerSource = spiPath != null && containsDirectoryResource(entry, spiPath);
        boolean classSource = classPath != null && containsDirectoryResource(entry, classPath);
        return new ScanHit(providerSource, classSource);
    }

    private static ScanHit scanJar(
            AotArchiveTask task, File file, @Nullable String spiPath, @Nullable String classPath) {
        try {
            var archive = task.archive(file);
            return new ScanHit(
                    spiPath != null && archive.fileSize(spiPath).isPresent(),
                    classPath != null && archive.fileSize(classPath).isPresent());
        } catch (IOException failure) {
            throw new UncheckedIOException(
                    "Failed to scan JAR file for SPI/metadata: " + file.getAbsolutePath(), failure);
        }
    }

    private static boolean containsDirectoryResource(File entry, String resourcePath) {
        try {
            Path rootLexicalPath = entry.toPath().normalize().toAbsolutePath();
            Path targetLexicalPath =
                    rootLexicalPath.resolve(resourcePath).normalize().toAbsolutePath();
            ensureConfined(rootLexicalPath, targetLexicalPath, resourcePath);
            if (!Files.exists(targetLexicalPath)) {
                return false;
            }
            Path rootRealPath = rootLexicalPath.toRealPath();
            Path targetRealPath = targetLexicalPath.toRealPath();
            ensureConfined(rootRealPath, targetRealPath, resourcePath);
            return Files.isRegularFile(targetRealPath);
        } catch (IOException _) {
            return false;
        }
    }

    private static void ensureConfined(Path rootPath, Path targetPath, String sourcePath) {
        if (!targetPath.startsWith(rootPath)) {
            throw new SecurityException("Directory traversal detected in path: " + sourcePath);
        }
    }

    public record ScanRequest(String spiServiceName, String binaryClassName) {

        static ScanRequest forLogConfigBinding(String binaryClassName) {
            return new ScanRequest(PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN, binaryClassName);
        }
    }

    public record ScannerResult(List<String> providerSources, List<String> classSources, int matchingEntries) {}

    private record ScanHit(boolean providerSource, boolean classSource) {

        private static final ScanHit NONE = new ScanHit(false, false);
    }
}
