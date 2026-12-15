package org.libprunus.core.plugin.aot.task;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import org.libprunus.buildguard.archive.ArchiveFormatViews;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;
import org.libprunus.core.plugin.aot.log.WhitelistResourceReader;

@DisableCachingByDefault(because = "Validates packaged library whitelist output")
public abstract class VerifyPackagedLibraryWhitelistTask extends AotArchiveTask {

    private static final String GENERATED_CLASS_PREFIX =
            PrunusPluginConstants.GENERATED_AOT_PACKAGE.replace('.', '/') + "/";

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getArchiveFile();

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getGeneratedWhitelist();

    @Classpath
    public abstract ConfigurableFileCollection getRuntimeClasspath();

    @TaskAction
    public void verify() throws IOException {
        File archive = getArchiveFile().get().getAsFile();
        try {
            var zip = archive(archive);
            String whitelistPath = PrunusPluginConstants.WHITELIST_RESOURCE_PATH;
            if (zip.fileSize(whitelistPath).isEmpty()) {
                throw new GradleException("Library JAR " + archive + " is missing " + whitelistPath);
            }

            String servicePath = PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH;
            if (zip.fileSize(servicePath).isPresent()) {
                throw forbiddenEntry(archive, servicePath);
            }
            String descriptorPath = PrunusPluginConstants.MODULE_DESCRIPTOR_PATH;
            if (zip.fileSize(descriptorPath).isPresent()
                    && !bindingModuleProviders(zip, descriptorPath).isEmpty()) {
                throw new GradleException("Library JAR " + archive + " declares a provider for "
                        + PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN + " in " + descriptorPath);
            }

            zip.names().stream()
                    .filter(name -> name.startsWith(GENERATED_CLASS_PREFIX) && name.endsWith(".class"))
                    .filter(name -> zip.fileSize(name).isPresent())
                    .sorted()
                    .findFirst()
                    .ifPresent(name -> {
                        throw forbiddenEntry(archive, name);
                    });
            verifyWhitelist(zip);
            var expected = getGeneratedWhitelist().get().getAsFile().toPath();
            if (!WhitelistResourceReader.matches(zip, expected)) {
                throw new GradleException("Library JAR " + archive + " differs from generated " + whitelistPath);
            }
        } catch (IOException exception) {
            throw new IOException("Failed to read library JAR " + archive, exception);
        }
    }

    private void verifyWhitelist(ArchiveFormatViews.Archive packaged) throws IOException {
        var unresolved = new HashSet<String>();
        for (String name : WhitelistResourceReader.packaged(packaged)) {
            if (name.indexOf('/') >= 0
                    || name.indexOf('\\') >= 0
                    || name.startsWith(".")
                    || name.endsWith(".")
                    || name.contains("..")) {
                throw new GradleException("Invalid packaged whitelist class name");
            }
            String resource = name.replace('.', '/') + ".class";
            if (packaged.fileSize(resource).isEmpty()
                    && ClassLoader.getPlatformClassLoader().getResource(resource) == null) {
                unresolved.add(resource);
            }
        }
        for (File dependency : getRuntimeClasspath()) {
            if (unresolved.isEmpty()) {
                return;
            }
            if (dependency.isDirectory()) {
                var root = dependency.toPath().toRealPath();
                for (var names = unresolved.iterator(); names.hasNext(); ) {
                    var candidate = root.resolve(names.next());
                    if (Files.isRegularFile(candidate) && candidate.toRealPath().startsWith(root)) {
                        names.remove();
                    }
                }
            } else if (dependency.isFile() && dependency.getName().endsWith(".jar")) {
                var indexed = archive(dependency);
                unresolved.removeIf(name -> indexed.fileSize(name).isPresent());
            }
        }
        if (!unresolved.isEmpty()) {
            throw new GradleException("Unresolvable packaged whitelist classes: "
                    + unresolved.stream().sorted().toList());
        }
    }

    private static GradleException forbiddenEntry(File archive, String entry) {
        return new GradleException("Library JAR " + archive + " contains forbidden entry " + entry);
    }
}
