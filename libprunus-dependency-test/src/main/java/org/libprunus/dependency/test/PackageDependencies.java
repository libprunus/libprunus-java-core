package org.libprunus.dependency.test;

import com.tngtech.archunit.ArchConfiguration;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.libprunus.dependency.test.DependencyTable.Unit;

public final class PackageDependencies {

    private static final String PROPERTY_PREFIX = "org.libprunus.dependency.test.";
    private static final Pattern PATH_SEPARATOR = Pattern.compile(Pattern.quote(File.pathSeparator));

    private PackageDependencies() {}

    /**
     * Checks the project's package dependencies for the source sets owned by the current test task.
     * The test JVM supplies properties prefixed with {@code org.libprunus.dependency.test.}:
     * {@code table} is the table path, {@code sourceSets} is a comma-separated list of source set names,
     * and {@code classes.<sourceSet>} lists compiled class directories separated by the platform path separator.
     */
    public static void check(String projectPath) {
        try {
            var rows = DependencyTable.read(Path.of(setting("table")));
            var failures = new ArrayList<String>();
            for (String sourceSet : setting("sourceSets").split(",")) {
                var context = new SourceSetDependencies.Context(projectPath, sourceSet);
                SourceSetDependencies.check(
                        context, sourceSetRows(rows, context), importClasses(classDirectories(sourceSet)), failures);
            }
            if (!failures.isEmpty()) {
                throw new AssertionError(String.join("\n", failures));
            }
        } catch (IOException exception) {
            throw new AssertionError("Cannot read package dependencies for " + projectPath, exception);
        }
    }

    private static Map<Unit, List<Unit>> sourceSetRows(
            Map<Unit, List<Unit>> rows, SourceSetDependencies.Context context) {
        var declared = new LinkedHashMap<Unit, List<Unit>>();
        rows.forEach((unit, targets) -> {
            if (belongsTo(unit, context)) {
                declared.put(
                        unit,
                        targets.stream()
                                .filter(target -> belongsTo(target, context))
                                .toList());
            }
        });
        return declared;
    }

    private static boolean belongsTo(Unit unit, SourceSetDependencies.Context context) {
        return unit.projectPath().equals(context.projectPath())
                && unit.sourceSet().equals(context.sourceSet());
    }

    private static List<Path> classDirectories(String sourceSet) {
        return PATH_SEPARATOR
                .splitAsStream(setting("classes." + sourceSet))
                .filter(directory -> !directory.isEmpty())
                .map(Path::of)
                .filter(Files::isDirectory)
                .toList();
    }

    private static String setting(String name) {
        var value = System.getProperty(PROPERTY_PREFIX + name);
        if (value == null) {
            throw new AssertionError("Missing test JVM property " + PROPERTY_PREFIX + name);
        }
        return value;
    }

    private static JavaClasses importClasses(List<Path> directories) {
        return ArchConfiguration.withThreadLocalScope(configuration -> {
            configuration.setResolveMissingDependenciesFromClassPath(false);
            return new ClassFileImporter().importPaths(directories);
        });
    }
}
