package org.libprunus.buildlogic;

import static java.nio.file.FileVisitResult.CONTINUE;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.plugins.BasePlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Delete;
import org.gradle.api.tasks.testing.Test;

public final class LocaleSafeTestReports implements Plugin<Project> {

    @Override
    public void apply(Project project) {
        // macOS fixes the file-name encoding (sun.jnu.encoding) at UTF-8. native.encoding does not track it.
        var encoding = project.getProviders().systemProperty("sun.jnu.encoding").getOrElse(StandardCharsets.UTF_8.name());
        if (Charset.forName(encoding).equals(StandardCharsets.UTF_8)) {
            return;
        }

        var tasks = project.getTasks();
        tasks.withType(Test.class).configureEach(test -> {
            var reports = test.getReports();
            reports.getHtml().getRequired().set(false);
            reports.getJunitXml().getRequired().set(true);
        });
        project.getPluginManager().withPlugin("base", ignored ->
                tasks.named(BasePlugin.CLEAN_TASK_NAME, Delete.class).configure(clean -> {
                    var buildDirectory = project.getLayout().getBuildDirectory();
                    var reportDirectory = project.getExtensions()
                            .getByType(JavaPluginExtension.class)
                            .getTestReportDir();
                    clean.doFirst("Remove old test reports", task -> removeReports(buildDirectory, reportDirectory));
                }));
    }

    // Gradle's DefaultDeleter cannot remove a non-ASCII name under a non-UTF-8 file-name encoding.
    private static void removeReports(Provider<Directory> buildDirectory, Provider<Directory> reportDirectory) {
        var build = buildDirectory.get().getAsFile().toPath().normalize();
        var reportPath = reportDirectory.get().getAsFile().toPath().normalize();
        if (!reportPath.startsWith(build) || reportPath.equals(build)) {
            return;
        }
        for (var parent = reportPath.getParent(); parent != null && parent.startsWith(build); parent = parent.getParent()) {
            if (Files.isSymbolicLink(parent)) {
                return;
            }
        }
        if (Files.notExists(reportPath, NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.walkFileTree(reportPath, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.delete(file);
                    return CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    Files.delete(directory);
                    return CONTINUE;
                }
            });
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not remove test reports from " + reportPath, failure);
        }
    }
}
