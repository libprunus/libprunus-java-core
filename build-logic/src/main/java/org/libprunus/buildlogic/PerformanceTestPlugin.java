package org.libprunus.buildlogic;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import info.solidsoft.gradle.pitest.PitestTask;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.VersionCatalogsExtension;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.jvm.JvmTestSuite;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.TaskCollection;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.testing.Test;
import org.gradle.language.base.plugins.LifecycleBasePlugin;
import org.gradle.testing.base.TestingExtension;

public final class PerformanceTestPlugin implements Plugin<Project> {

    private static final String SUITE_NAME = "performanceTest";
    private static final String SKIP_PROPERTY = "libprunusSkipPerformanceTests";

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(JavaPlugin.class);
        boolean skip = project.getProviders()
                .gradleProperty(SKIP_PROPERTY)
                .map(PerformanceTestPlugin::parseSkip)
                .getOrElse(false);

        var suites = project.getExtensions().getByType(TestingExtension.class).getSuites();
        var suite = suites.register(SUITE_NAME, JvmTestSuite.class, measurement -> {
            configureDependencies(project, measurement);
            measurement.getTargets().configureEach(target -> target.getTestTask().configure(task -> {
                task.setMaxParallelForks(1);
                task.setForkEvery(0);
                task.onlyIf(SKIP_PROPERTY + " is false", ignored -> !skip);
                task.mustRunAfter((Callable<?>) () -> mainBuildPredecessors(project));
            }));
        });
        project.getTasks().named(LifecycleBasePlugin.CHECK_TASK_NAME).configure(check -> check.dependsOn(suite));
    }

    private static boolean parseSkip(String value) {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new GradleException(SKIP_PROPERTY + " must be 'true' or 'false', got '" + value + "'");
        };
    }

    private static void configureDependencies(Project project, JvmTestSuite suite) {
        var catalog = project.getExtensions().getByType(VersionCatalogsExtension.class).named("libs");
        JavaBuildLogic.declareTestDependencies(project, catalog, suite);
        suite.getDependencies().getImplementation().add(project.getDependencies().project());

        var configurations = project.getConfigurations();
        // Measurement tests can compile against dependencies used internally by the code under test.
        configurations.named(suite.getSources().getImplementationConfigurationName()).configure(configuration ->
                configuration.extendsFrom(configurations.getByName(JavaPlugin.IMPLEMENTATION_CONFIGURATION_NAME)));
    }

    public static void registerPredecessor(Project project, TaskProvider<? extends Task> predecessor) {
        for (var candidate : project.getRootProject().getAllprojects()) {
            candidate.getPlugins().withType(PerformanceTestPlugin.class, ignored -> candidate
                    .getTasks()
                    .withType(Test.class)
                    .named((Spec<String>) SUITE_NAME::equals)
                    .configureEach(task -> task.mustRunAfter(predecessor)));
        }
    }

    static boolean isOrdinaryTest(String taskName) {
        return !SUITE_NAME.equals(taskName);
    }

    private static List<TaskCollection<? extends Task>> mainBuildPredecessors(Project project) {
        return project.getRootProject().getAllprojects().stream()
                .flatMap(candidate -> {
                    var tasks = candidate.getTasks();
                    var tests = tasks.withType(Test.class);
                    if (candidate.getPlugins().hasPlugin(PerformanceTestPlugin.class)
                            && candidate.getPath().compareTo(project.getPath()) >= 0) {
                        tests = tests.named(PerformanceTestPlugin::isOrdinaryTest);
                    }
                    return Stream.<TaskCollection<? extends Task>>of(tests, tasks.withType(PitestTask.class));
                })
                .toList();
    }
}
