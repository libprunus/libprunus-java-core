package org.libprunus.core.plugin.aot;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.bytebuddy.build.gradle.IncrementalResolver;
import org.gradle.api.logging.Logger;
import org.gradle.api.provider.Provider;
import org.gradle.work.FileChange;

// byteBuddy only reweaves changed .class files, but editing the registry redefines what every matched
// class must look like - without this the rest keep their previous weaving until a clean build.
final class RegistryAwareIncrementalResolver implements IncrementalResolver {

    private final Provider<String> registryClassName;

    // Read per execution, not captured here: the registry may be set after configureByteBuddy runs.
    RegistryAwareIncrementalResolver(Provider<String> registryClassName) {
        this.registryClassName = registryClassName;
    }

    @Override
    public List<File> apply(
            Logger logger, Iterable<FileChange> changes, File sourceRoot, File targetRoot, Iterable<File> classPath) {
        // Gradle does not promise the change iterable can be traversed twice, and it is read twice here.
        List<FileChange> changeList = new ArrayList<>();
        changes.forEach(changeList::add);
        String registryName = registryClassName.getOrElse("");
        boolean registryChanged = !registryName.isBlank() && containsRegistry(changeList, registryName);
        // Must run even when every file is returned below: it deletes the target of each REMOVED source
        // and nothing else does, so short-circuiting this leaves ghost classes in the output forever.
        List<File> changed = ForChangedFiles.INSTANCE.apply(logger, changeList, sourceRoot, targetRoot, classPath);
        return registryChanged ? allFilesUnder(sourceRoot) : changed;
    }

    private static boolean containsRegistry(List<FileChange> changes, String registryClassName) {
        String registryClassFilePath = registryClassName.replace('.', '/') + ".class";
        return changes.stream().anyMatch(change -> registryClassFilePath.equals(change.getNormalizedPath()));
    }

    private static List<File> allFilesUnder(File sourceRoot) {
        Path root = sourceRoot.toPath();
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile).map(Path::toFile).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
