package org.libprunus.core.plugin.buildlogic;

import com.diffplug.gradle.spotless.SpotlessExtension;
import com.diffplug.gradle.spotless.SpotlessPlugin;
import com.github.jk1.license.LicenseReportExtension;
import com.github.jk1.license.LicenseReportPlugin;
import com.github.jk1.license.filter.DependencyFilter;
import com.github.jk1.license.filter.LicenseBundleNormalizer;
import info.solidsoft.gradle.pitest.PitestPlugin;
import info.solidsoft.gradle.pitest.PitestPluginExtension;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import net.ltgt.gradle.errorprone.ErrorProneOptions;
import net.ltgt.gradle.errorprone.ErrorPronePlugin;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.plugins.ExtensionAware;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.api.tasks.testing.Test;
import org.gradle.api.tasks.testing.logging.TestExceptionFormat;
import org.gradle.api.tasks.testing.logging.TestLogEvent;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.testing.jacoco.plugins.JacocoPlugin;
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification;
import org.gradle.testing.jacoco.tasks.JacocoReport;
import org.gradle.testing.jacoco.tasks.rules.JacocoViolationRule;

public final class JavaBuildLogic {

    private static final String TOOL_VERSIONS = "/libprunus-tool-versions.properties";
    private static final String ENUM_CHECK = "ExplicitEnumLabels";
    private static final String UTF_8 = StandardCharsets.UTF_8.name();
    private static final String API = "api";
    private static final String ERRORPRONE = "errorprone";
    private static final String IMPLEMENTATION = "implementation";
    private static final String TEST_IMPLEMENTATION = "testImplementation";
    private static final String TEST_RUNTIME_ONLY = "testRuntimeOnly";
    private static final String CHECK_TASK = "check";
    private static final String MAX_PARALLEL_FORKS_PROPERTY = "prunus.test.maxParallelForks";
    private static final String RUNTIME_CLASSPATH = "runtimeClasspath";
    private static final String CHECK_LICENSE_TASK = "checkLicense";
    private static final String ALLOWED_LICENSES_FILE = "config/allowed-licenses.json";

    private static final List<String> COMPILER_ARGS =
            List.of("-parameters", "-Xlint:all,-serial,-processing,-classfile,-this-escape", "-Werror");

    private static final List<TestLogEvent> TEST_LOG_EVENTS =
            List.of(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED);

    private final Project project;
    private final Provider<Integer> maxParallelForks;
    private final JavaBuildExtension javaBuild;
    private final Properties toolVersions;

    public JavaBuildLogic(Project project, JavaBuildExtension javaBuild) {
        this.project = project;
        var providers = project.getProviders();
        maxParallelForks = providers
                .gradleProperty(MAX_PARALLEL_FORKS_PROPERTY)
                .map(Integer::parseInt)
                .orElse(providers.provider(
                        () -> Math.max(1, Runtime.getRuntime().availableProcessors() / 2)));
        this.javaBuild = javaBuild;
        this.toolVersions = loadToolVersions();
    }

    public void apply() {
        applyNecessaryPlugins();
        configureJava();
        configureJacoco();
        configureTest();
        LocaleSafeTestReports.configure(project);
        configureSpotless();
        configureErrorProne();
        configurePitest();
        configureLicenseGate();
    }

    private void applyNecessaryPlugins() {
        var pluginManager = project.getPluginManager();

        pluginManager.apply(JacocoPlugin.class);
        pluginManager.apply(JavaPlugin.class);
        pluginManager.apply(SpotlessPlugin.class);
        pluginManager.apply(ErrorPronePlugin.class);
    }

    private void configureJava() {
        JavaPluginExtension javaExtension = project.getExtensions().getByType(JavaPluginExtension.class);

        javaExtension
                .getToolchain()
                .getLanguageVersion()
                .set(javaBuild.getTargetJavaVersion().map(JavaLanguageVersion::of));

        javaExtension.withSourcesJar();
        javaExtension.withJavadocJar();

        project.getTasks().withType(JavaCompile.class).configureEach(task -> {
            var options = task.getOptions();
            options.setEncoding(UTF_8);
            options.getCompilerArgs().addAll(COMPILER_ARGS);
            options.getRelease().set(javaBuild.getTargetJavaVersion());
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
                new CoverageRuleSpec("INSTRUCTION", javaBuild.getInstructionCoverageThreshold()),
                new CoverageRuleSpec("LINE", javaBuild.getLineCoverageThreshold()),
                new CoverageRuleSpec("BRANCH", javaBuild.getBranchCoverageThreshold()));

        project.afterEvaluate(evaluated -> project.getTasks()
                .withType(JacocoCoverageVerification.class)
                .configureEach(verification -> verification.getViolationRules().rule(rule -> {
                    rule.setEnabled(true);
                    for (CoverageRuleSpec spec : specs) {
                        addCoverageLimit(
                                rule, spec.jacocoCounter(), spec.threshold().get());
                    }
                })));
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

    private record CoverageRuleSpec(String jacocoCounter, Provider<Double> threshold) {}

    private void configureTest() {
        declareTestDependencies();
        configureTestTasks();
        configureSpock();
    }

    private void declareTestDependencies() {
        var dependencies = project.getDependencies();
        dependencies.add(TEST_RUNTIME_ONLY, "org.junit.platform:junit-platform-launcher");
    }

    private void configureTestTasks() {
        project.getTasks().withType(Test.class).configureEach(test -> {
            test.useJUnitPlatform();
            test.setMaxParallelForks(maxParallelForks.get());
            test.testLogging(testLogging -> {
                testLogging.setEvents(TEST_LOG_EVENTS);
                testLogging.setExceptionFormat(TestExceptionFormat.FULL);
            });
            test.finalizedBy(project.getTasks().withType(JacocoReport.class));
        });
    }

    private void configureSpock() {
        project.afterEvaluate(evaluated -> {
            if (!javaBuild.getSpockEnabled().get()) {
                return;
            }
            project.getPluginManager().apply("groovy");
            var dependencies = project.getDependencies();
            // Strict on the declared dependency: a strict version arriving via a platform fails resolution and cannot
            // override the BOM.
            dependencies.add(TEST_IMPLEMENTATION, "org.apache.groovy:groovy:" + requiredToolVersion("groovy") + "!!");
            dependencies.add(TEST_IMPLEMENTATION, "org.spockframework:spock-core:" + requiredToolVersion("spock"));
            configureSpotlessGroovy();
        });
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

        spotless.kotlinGradle(kotlinGradleExtension -> {
            kotlinGradleExtension.target("**/*.gradle.kts");
            kotlinGradleExtension.targetExclude("**/build/**");

            kotlinGradleExtension.trimTrailingWhitespace();
            kotlinGradleExtension.endWithNewline();
        });
    }

    private void configureSpotlessGroovy() {
        project.getExtensions().getByType(SpotlessExtension.class).groovy(groovyExtension -> {
            groovyExtension.target("src/**/*.groovy");
            groovyExtension.targetExclude("**/build/generated/**/*.groovy");

            groovyExtension.importOrder();
            groovyExtension.removeSemicolons();
            groovyExtension.trimTrailingWhitespace();
            groovyExtension.leadingTabsToSpaces(4);
            groovyExtension.endWithNewline();
        });
    }

    private static File compilerRoot(String resource) {
        var location = Objects.requireNonNull(JavaBuildLogic.class.getResource(resource), resource);
        try {
            if (location.openConnection() instanceof JarURLConnection archive) {
                return Path.of(archive.getJarFileURL().toURI()).toFile();
            }
            var path = Path.of(location.toURI());
            for (var ignored : Path.of(resource.substring(1))) {
                path = Objects.requireNonNull(path.getParent());
            }
            return path.toFile();
        } catch (IOException | URISyntaxException failure) {
            throw new GradleException("Cannot locate the enum checker input " + resource, failure);
        }
    }

    private void configureErrorProne() {
        var dependencies = project.getDependencies();
        // JSpecify annotations are RUNTIME-retained and part of the published nullness contract: never compileOnly;
        // implementation reaches application runtimes, api (once java-library is applied) reaches library consumers.
        var jspecify = "org.jspecify:jspecify:" + requiredToolVersion("jspecify");
        dependencies.add(IMPLEMENTATION, jspecify);
        // Declared twice on purpose: java-library may be applied after this plugin, so the api leg
        // cannot be an either/or - implementation extends api, making the overlap free.
        project.getPluginManager().withPlugin("java-library", plugin -> dependencies.add(API, jspecify));
        dependencies.add(
                ERRORPRONE, "com.google.errorprone:error_prone_core:" + requiredToolVersion("errorprone-core"));
        dependencies.add(ERRORPRONE, "com.uber.nullaway:nullaway:" + requiredToolVersion("nullaway"));

        var checker = "/" + JavaBuildLogic.class.getPackageName().replace('.', '/') + "/" + ENUM_CHECK + ".class";
        dependencies.add(ERRORPRONE, project.files(compilerRoot(checker), compilerRoot(TOOL_VERSIONS)));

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
            errorProne.error(ENUM_CHECK);
            if (task.getName().equals(mainCompileTaskName)) {
                errorProne.error("RequireExplicitNullMarking");
            }
        });
    }

    private void configurePitest() {
        // Applied eagerly so consumers can configure pitest { } in their build script; pitestCheckEnabled only gates
        // wiring.
        project.getPluginManager().apply(PitestPlugin.class);
        var pitest = project.getExtensions().getByType(PitestPluginExtension.class);
        pitest.getPitestVersion().set(requiredToolVersion("pitest"));
        pitest.getJunit5PluginVersion().set(requiredToolVersion("pitest-junit5"));
        pitest.getThreads().convention(maxParallelForks);
        pitest.getMutationThreshold().set(javaBuild.getMutationThreshold());
        pitest.getMutationThreshold().disallowChanges();
        pitest.getOutputFormats().set(List.of("XML", "HTML"));
        pitest.getFailWhenNoMutations().set(false);
        pitest.getJvmArgs().add("--add-opens=java.base/java.lang=ALL-UNNAMED");

        var tasks = project.getTasks();
        var pitestTask = tasks.named(PitestPlugin.PITEST_TASK_NAME);
        pitestTask.configure(task -> task.mustRunAfter(tasks.withType(Test.class)));
        project.afterEvaluate(evaluated -> {
            if (javaBuild.getPitestCheckEnabled().get()) {
                tasks.named(CHECK_TASK).configure(task -> task.dependsOn(pitestTask));
            }
        });
    }

    private static Properties loadToolVersions() {
        var versions = new Properties();
        try (var stream = JavaBuildLogic.class.getResourceAsStream(TOOL_VERSIONS)) {
            if (stream == null) {
                throw new GradleException("libprunus-tool-versions.properties is missing from the plugin classpath");
            }
            versions.load(stream);
        } catch (IOException e) {
            throw new GradleException("Failed to read libprunus-tool-versions.properties", e);
        }
        return versions;
    }

    private String requiredToolVersion(String key) {
        var version = toolVersions.getProperty(key);
        if (version == null) {
            throw new GradleException("libprunus-tool-versions.properties has no version '" + key + "'");
        }
        return version;
    }

    private void configureLicenseGate() {
        project.afterEvaluate(evaluated -> {
            if (!javaBuild.getLicenseGateEnabled().get()) {
                return;
            }
            project.getPluginManager().apply(LicenseReportPlugin.class);
            LicenseReportExtension licenseReport = project.getExtensions().getByType(LicenseReportExtension.class);
            // Not the root project: reading it is cross-project state access, and this plugin runs downstream.
            licenseReport.allowedLicensesFile = project.getLayout()
                    .getSettingsDirectory()
                    .file(ALLOWED_LICENSES_FILE)
                    .getAsFile();
            licenseReport.configurations = new String[] {RUNTIME_CLASSPATH};
            licenseReport.filters = new DependencyFilter[] {new LicenseBundleNormalizer()};

            project.getTasks().named(CHECK_TASK).configure(task -> task.dependsOn(CHECK_LICENSE_TASK));
        });
    }
}
