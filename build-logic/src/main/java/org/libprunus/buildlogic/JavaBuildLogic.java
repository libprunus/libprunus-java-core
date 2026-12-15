package org.libprunus.buildlogic;

import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import info.solidsoft.gradle.pitest.PitestPlugin;
import info.solidsoft.gradle.pitest.PitestPluginExtension;
import net.ltgt.gradle.errorprone.ErrorProneOptions;
import net.ltgt.gradle.errorprone.ErrorPronePlugin;
import org.cyclonedx.Version;
import org.cyclonedx.gradle.CyclonedxDirectTask;
import org.cyclonedx.gradle.CyclonedxPlugin;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.artifacts.MinimalExternalModuleDependency;
import org.gradle.api.artifacts.VersionCatalog;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.ExtensionAware;
import org.gradle.api.plugins.GroovyPlugin;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.plugins.JvmTestSuitePlugin;
import org.gradle.api.plugins.jvm.JvmTestSuite;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.ClasspathNormalizer;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.api.tasks.testing.Test;
import org.gradle.api.tasks.testing.logging.TestExceptionFormat;
import org.gradle.api.tasks.testing.logging.TestLogEvent;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.process.CommandLineArgumentProvider;
import org.gradle.testing.jacoco.plugins.JacocoPlugin;
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification;
import org.gradle.testing.jacoco.tasks.JacocoReport;
import org.gradle.testing.jacoco.tasks.rules.JacocoViolationRule;
import org.gradle.testing.base.TestingExtension;

import com.diffplug.gradle.spotless.SpotlessExtension;
import com.diffplug.gradle.spotless.SpotlessPlugin;
import com.github.jk1.license.LicenseReportExtension;
import com.github.jk1.license.LicenseReportPlugin;
import com.github.jk1.license.filter.DependencyFilter;
import com.github.jk1.license.filter.LicenseBundleNormalizer;

final class JavaBuildLogic {

    private static final int JAVA_VERSION = 25;
    private static final String UTF_8 = StandardCharsets.UTF_8.name();
    private static final double COVERAGE_THRESHOLD = 0.9;
    private static final int MUTATION_THRESHOLD = 70;
    private static final String API = "api";
    private static final String ERRORPRONE = "errorprone";
    private static final String RUNTIME_CLASSPATH = "runtimeClasspath";
    private static final String CHECK_TASK = "check";
    private static final String CYCLONEDX_DIRECT_BOM_TASK = "cyclonedxDirectBom";
    private static final String CHECK_LICENSE_TASK = "checkLicense";
    private static final String SBOM_REPORT_PATH = "reports/sbom/bom.json";
    private static final String ALLOWED_LICENSES_FILE = "config/allowed-licenses.json";
    private static final String MAX_PARALLEL_FORKS_PROPERTY = "prunus.test.maxParallelForks";
    private static final String TEST_KIT_DIRECTORY_PROPERTY = "org.gradle.testkit.dir";
    private static final String PACKAGE_DEPENDENCY_PROPERTY = "org.libprunus.dependency.test.";

    // Leave headroom for ordinary test runs under load while bounding stalled workers.
    private static final Duration TEST_TASK_TIMEOUT = Duration.ofMinutes(30);
    // Bounds a stalled PIT run; must exceed the longest legitimate mutation run.
    private static final Duration PITEST_TASK_TIMEOUT = Duration.ofMinutes(110);

    private static final List<String> COMPILER_ARGS =
            List.of("-parameters", "-Xlint:all,-serial,-processing,-classfile,-this-escape", "-Werror");

    private static final List<TestLogEvent> TEST_LOG_EVENTS =
            List.of(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED);

    private final Project project;
    private final Provider<Integer> maxParallelForks;
    private final VersionCatalog libs;

    JavaBuildLogic(Project project, VersionCatalog libs) {
        this.project = project;
        var providers = project.getProviders();
        maxParallelForks = providers.gradleProperty(MAX_PARALLEL_FORKS_PROPERTY)
                .map(Integer::parseInt)
                .orElse(providers.provider(() -> Math.max(1, Runtime.getRuntime().availableProcessors() / 2)));
        this.libs = libs;
    }

    void apply() {
        applyNecessaryPlugins();
        configureJava();
        configureJacoco();
        configureTest();
        configureSpotless();
        configureErrorProne();
        configurePitest();

        configureInternalBom();
        configureSbomAndLicenseGate();
    }

    private void applyNecessaryPlugins() {
        var pluginManager = project.getPluginManager();

        pluginManager.apply(GroovyPlugin.class);
        pluginManager.apply(JacocoPlugin.class);
        pluginManager.apply(JavaLibraryPlugin.class);
        pluginManager.apply(SpotlessPlugin.class);
        pluginManager.apply(CyclonedxPlugin.class);
        pluginManager.apply(LicenseReportPlugin.class);
    }

    private void configureJava() {
        JavaPluginExtension javaExtension = project.getExtensions().getByType(JavaPluginExtension.class);
        javaExtension.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(JAVA_VERSION));

        javaExtension.withSourcesJar();
        javaExtension.withJavadocJar();

        project.getTasks().withType(JavaCompile.class).configureEach(task -> {
            var options = task.getOptions();
            options.setEncoding(UTF_8);
            options.getCompilerArgs().addAll(COMPILER_ARGS);
            options.getRelease().set(JAVA_VERSION);
        });

        project.getTasks().withType(Javadoc.class).configureEach(task -> {
            var options = (StandardJavadocDocletOptions) task.getOptions();
            options.setEncoding(UTF_8);
            options.setCharSet(UTF_8);
            options.setDocEncoding(UTF_8);
            options.addBooleanOption("Xdoclint:all,-missing", true);
        });
    }

    private void configureJacoco() {
        configureJacocoReportFormats();
        configureJacocoCoverageThresholds();
        bindJacocoVerificationToCheck();
    }

    private void configureJacocoReportFormats() {
        project.getTasks().withType(JacocoReport.class).configureEach(report -> {
            var reports = report.getReports();
            reports.getCsv().getRequired().set(false);
            reports.getHtml().getRequired().set(true);
            reports.getXml().getRequired().set(true);
        });
    }

    private void configureJacocoCoverageThresholds() {
        List<CoverageRuleSpec> specs = List.of(
                new CoverageRuleSpec("INSTRUCTION", COVERAGE_THRESHOLD),
                new CoverageRuleSpec("LINE", COVERAGE_THRESHOLD),
                new CoverageRuleSpec("BRANCH", COVERAGE_THRESHOLD));

        project.getTasks().withType(JacocoCoverageVerification.class).configureEach(verification ->
                verification.getViolationRules().rule(rule -> {
                    rule.setEnabled(true);
                    for (CoverageRuleSpec spec : specs) {
                        addCoverageLimit(rule, spec.jacocoCounter(), spec.threshold());
                    }
                }));
    }

    private void bindJacocoVerificationToCheck() {
        var tasks = project.getTasks();
        tasks.named(CHECK_TASK).configure(task -> task.dependsOn(tasks.withType(JacocoCoverageVerification.class)));
    }

    private void addCoverageLimit(JacocoViolationRule rule, String counter, double threshold) {
        rule.limit(limit -> {
            limit.setCounter(counter);
            limit.setValue("COVEREDRATIO");
            limit.setMinimum(BigDecimal.valueOf(threshold));
        });
    }

    private record CoverageRuleSpec(String jacocoCounter, double threshold) {}

    private void configureTest() {
        project.getExtensions().getByType(TestingExtension.class).getSuites()
                .named(JvmTestSuitePlugin.DEFAULT_TEST_SUITE_NAME, JvmTestSuite.class)
                .configure(suite -> declareTestDependencies(project, libs, suite));
        configureTestTasks();
        project.afterEvaluate(evaluated -> configurePackageDependencyTests());
    }

    static void declareTestDependencies(Project project, VersionCatalog libs, JvmTestSuite suite) {
        suite.useSpock(requiredVersion(libs, "spock"));
        var dependencies = project.getDependencies();

        // Strict on the declared dependency, not in libprunus-bom: a platform's strict constraint is transitive and
        // collides with Spring Boot's Groovy 5 instead of downgrading it.
        dependencies.addProvider(
                suite.getSources().getImplementationConfigurationName(),
                requiredLibrary(libs, "groovy-core"),
                (MinimalExternalModuleDependency groovy) ->
                        groovy.version(version -> version.strictly(requiredVersion(libs, "groovy"))));
    }

    private void configureTestTasks() {
        var testKitDirectory = testKitDirectory();
        project.getTasks().withType(Test.class).configureEach(test -> {
            test.useJUnitPlatform();
            if (PerformanceTestPlugin.isOrdinaryTest(test.getName())) {
                test.setMaxParallelForks(maxParallelForks.get());
            }
            test.getTimeout().set(TEST_TASK_TIMEOUT);
            test.getJvmArgumentProviders().add(new TestKitDirectoryArgument(testKitDirectory));
            test.testLogging(testLogging -> {
                testLogging.setEvents(TEST_LOG_EVENTS);
                testLogging.setExceptionFormat(TestExceptionFormat.FULL);
            });
            test.finalizedBy(project.getTasks().withType(JacocoReport.class));
        });
    }

    private void configurePackageDependencyTests() {
        var table = project.getRootProject().getLayout().getProjectDirectory()
                .file("config/build-guards/dependencies.json");
        var sourceSets = project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
        var suites = project.getExtensions().getByType(TestingExtension.class).getSuites();
        suites.withType(JvmTestSuite.class).configureEach(suite -> {
            boolean defaultSuite = suite.getName().equals(JvmTestSuitePlugin.DEFAULT_TEST_SUITE_NAME);
            if (!defaultSuite && PerformanceTestPlugin.isOrdinaryTest(suite.getName())) {
                return;
            }
            var classes = new LinkedHashMap<String, FileCollection>();
            if (defaultSuite) {
                var main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
                classes.put(main.getName(), main.getOutput().getClassesDirs());
                var fixtures = sourceSets.findByName("testFixtures");
                if (fixtures != null) {
                    classes.put(fixtures.getName(), fixtures.getOutput().getClassesDirs());
                }
                var modulePathTests = sourceSets.findByName("modulePathTest");
                if (modulePathTests != null) {
                    classes.put(modulePathTests.getName(), modulePathTests.getOutput().getClassesDirs());
                }
            }
            var tests = suite.getSources();
            classes.put(tests.getName(), tests.getOutput().getClassesDirs());
            var directory = project.getLayout().getProjectDirectory().getAsFile();
            suite.getTargets().configureEach(target -> target.getTestTask().configure(test -> {
                test.getInputs().files(table).withPropertyName("packageDependencyTable")
                        .withPathSensitivity(PathSensitivity.NONE);
                classes.forEach((name, roots) -> test.getInputs().files(roots)
                        .withPropertyName("packageDependencyClasses." + name)
                        .withNormalizer(ClasspathNormalizer.class));
                test.getJvmArgumentProviders().add(new PackageDependencyArguments(table, classes, directory));
            }));
        });
    }

    private static final class PackageDependencyArguments implements CommandLineArgumentProvider {

        private final File table;
        private final Map<String, FileCollection> classes;
        private final File projectDirectory;

        private PackageDependencyArguments(RegularFile table, Map<String, FileCollection> classes, File projectDirectory) {
            this.table = table.getAsFile();
            this.classes = classes;
            this.projectDirectory = projectDirectory;
        }

        @Input
        public List<String> getSourceSets() {
            return List.copyOf(classes.keySet());
        }

        @Input
        public Map<String, List<String>> getDirectoryLayout() {
            var layout = new LinkedHashMap<String, List<String>>();
            var base = projectDirectory.toPath();
            classes.forEach((name, roots) -> layout.put(name, roots.getFiles().stream()
                    .map(file -> base.relativize(file.toPath()).toString().replace(File.separatorChar, '/'))
                    .toList()));
            return layout;
        }

        @Override
        public Iterable<String> asArguments() {
            var arguments = new ArrayList<String>();
            arguments.add("-D" + PACKAGE_DEPENDENCY_PROPERTY + "table=" + table.getAbsolutePath());
            arguments.add("-D" + PACKAGE_DEPENDENCY_PROPERTY + "sourceSets=" + String.join(",", getSourceSets()));
            classes.forEach((sourceSet, directories) -> arguments.add(
                    "-D" + PACKAGE_DEPENDENCY_PROPERTY + "classes." + sourceSet + "=" + directories.getAsPath()));
            return arguments;
        }
    }

    private File testKitDirectory() {
        // TestKit uses this as the nested Gradle user home. A persistent subdirectory
        // retains its caches separately from the outer Gradle user home.
        return new File(project.getGradle().getGradleUserHomeDir(), "test-kit");
    }

    private static String testKitJvmArgument(File directory) {
        return "-D" + TEST_KIT_DIRECTORY_PROPERTY + "=" + directory.getAbsolutePath();
    }

    private static final class TestKitDirectoryArgument implements CommandLineArgumentProvider {

        private final File directory;

        TestKitDirectoryArgument(File directory) {
            this.directory = directory;
        }

        @Internal
        public File getDirectory() {
            return directory;
        }

        @Override
        public Iterable<String> asArguments() {
            return List.of(testKitJvmArgument(directory));
        }
    }

    private void configureSpotless() {
        var spotless = project.getExtensions().getByType(SpotlessExtension.class);

        spotless.java(javaExtension -> {
            javaExtension.target("src/**/*.java");
            javaExtension.targetExclude("**/build/generated/**/*.java");

            javaExtension.palantirJavaFormat();
            javaExtension.removeUnusedImports();
            javaExtension.importOrder();
            javaExtension.trimTrailingWhitespace();
            javaExtension.endWithNewline();
        });

        spotless.groovy(groovyExtension -> {
            groovyExtension.target("src/**/*.groovy");
            groovyExtension.targetExclude("**/build/generated/**/*.groovy");

            groovyExtension.importOrder();
            groovyExtension.removeSemicolons();
            groovyExtension.trimTrailingWhitespace();
            groovyExtension.leadingTabsToSpaces(4);
            groovyExtension.endWithNewline();
        });

        spotless.kotlinGradle(kotlinGradleExtension -> {
            kotlinGradleExtension.target("**/*.gradle.kts");
            kotlinGradleExtension.targetExclude("**/build/**");

            kotlinGradleExtension.trimTrailingWhitespace();
            kotlinGradleExtension.endWithNewline();
        });
    }

    private void configureErrorProne() {
        project.getPluginManager().apply(ErrorPronePlugin.class);
        var dependencies = project.getDependencies();
        dependencies.add(API, requiredLibrary(libs, "jspecify"));
        dependencies.add(ERRORPRONE, requiredLibrary(libs, "errorprone-core"));
        dependencies.add(ERRORPRONE, requiredLibrary(libs, "nullaway"));

        // Only main is production code: testFixtures, jmh and Spring Boot's generated aot sources are not null-marked.
        var mainCompileTaskName = project.getExtensions()
                .getByType(JavaPluginExtension.class)
                .getSourceSets()
                .getByName(SourceSet.MAIN_SOURCE_SET_NAME)
                .getCompileJavaTaskName();
        project.getTasks().withType(JavaCompile.class).configureEach(task -> {
            var errorProne =
                    ((ExtensionAware) task.getOptions()).getExtensions().getByType(ErrorProneOptions.class);
            errorProne.getDisableAllChecks().set(true);
            errorProne.error("NullAway");
            errorProne.option("NullAway:OnlyNullMarked", "true");
            errorProne.option("NullAway:JSpecifyMode", "true");
            // javac accepts a non-exhaustive enum switch statement and silently dispatches to nothing.
            errorProne.error("MissingCasesInEnumSwitch");
            if (task.getName().equals(mainCompileTaskName)) {
                errorProne.error("RequireExplicitNullMarking");
            }
        });
    }

    private void configurePitest() {
        project.getPluginManager().apply(PitestPlugin.class);
        var pitest = project.getExtensions().getByType(PitestPluginExtension.class);
        pitest.getPitestVersion().set(requiredVersion(libs, "pitest-core"));
        pitest.getJunit5PluginVersion().set(requiredVersion(libs, "pitest-junit5"));
        pitest.getThreads().convention(maxParallelForks);
        pitest.getMutationThreshold().set(MUTATION_THRESHOLD);
        pitest.getOutputFormats().set(List.of("XML", "HTML"));
        pitest.getFailWhenNoMutations().set(false);
        pitest.getJvmArgs().add("--add-opens=java.base/java.lang=ALL-UNNAMED");
        pitest.getJvmArgs().add(testKitJvmArgument(testKitDirectory()));

        var tasks = project.getTasks();
        var pitestTask = tasks.named(PitestPlugin.PITEST_TASK_NAME);
        pitestTask.configure(task -> {
            task.mustRunAfter(tasks.withType(Test.class).named(PerformanceTestPlugin::isOrdinaryTest));
            task.getTimeout().set(PITEST_TASK_TIMEOUT);
        });
        tasks.named(CHECK_TASK).configure(task -> task.dependsOn(pitestTask));
    }

    private static Provider<MinimalExternalModuleDependency> requiredLibrary(VersionCatalog libs, String alias) {
        return libs.findLibrary(alias)
                .orElseThrow(() -> new GradleException("Version catalog 'libs' has no library '" + alias + "'"));
    }

    private static String requiredVersion(VersionCatalog libs, String alias) {
        return libs.findVersion(alias)
                .orElseThrow(() -> new GradleException("Version catalog 'libs' has no version '" + alias + "'"))
                .getRequiredVersion();
    }

    private void configureInternalBom() {
        var dependencies = project.getDependencies();

        dependencies.add(
                API,
                dependencies.platform(dependencies.project(Map.of("path", ":libprunus-bom"))));
    }

    private void configureSbomAndLicenseGate() {
        configureCycloneDxSbom();
        configureLicenseGate();
    }

    private void configureCycloneDxSbom() {
        Provider<RegularFile> sbomJson =
                project.getLayout().getBuildDirectory().file(SBOM_REPORT_PATH);

        var tasks = project.getTasks();
        tasks.named(CYCLONEDX_DIRECT_BOM_TASK, CyclonedxDirectTask.class).configure(task -> {
            task.getIncludeConfigs().set(List.of(RUNTIME_CLASSPATH));
            task.getSchemaVersion().set(Version.VERSION_16);
            task.getFailOnUnresolvedDependencies().set(true);
            task.getJsonOutput().set(sbomJson);
            task.getXmlOutput().unsetConvention();
        });
        tasks.named(CHECK_TASK).configure(task -> task.dependsOn(CYCLONEDX_DIRECT_BOM_TASK));
    }

    private void configureLicenseGate() {
        LicenseReportExtension licenseReport =
                project.getExtensions().getByType(LicenseReportExtension.class);
        // Not the root project: reading it is cross-project state access.
        licenseReport.allowedLicensesFile = project.getLayout()
                .getSettingsDirectory()
                .file(ALLOWED_LICENSES_FILE)
                .getAsFile();
        licenseReport.configurations = new String[] {RUNTIME_CLASSPATH};
        licenseReport.filters = new DependencyFilter[] {new LicenseBundleNormalizer()};

        project.getTasks().named(CHECK_TASK).configure(task -> task.dependsOn(CHECK_LICENSE_TASK));
    }
}
