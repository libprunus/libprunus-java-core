package org.libprunus.core.plugin.buildlogic

import java.util.regex.Pattern
import spock.lang.Specification
import spock.lang.TempDir

class JavaBuildLogicProfileParityIntegrationSpec extends Specification {

    private static final String BUILD_LOGIC_SOURCE = "build-logic/src/main/java/org/libprunus/buildlogic/JavaBuildLogic.java"
    private static final String BUILD_LOGIC_LOCALE_REPORTS_SOURCE =
            "build-logic/src/main/java/org/libprunus/buildlogic/LocaleSafeTestReports.java"
    private static final String PLUGIN_LOCALE_REPORTS_SOURCE =
            "libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/buildlogic/LocaleSafeTestReports.java"
    private static final String BUILD_LOGIC_SCRIPT = "build-logic/build.gradle.kts"
    private static final String FOUNDATION_SCRIPT = "build-foundation/build-guard-foundation/build.gradle.kts"
    private static final String PLUGIN_BUILD_LOGIC_SOURCE =
            "libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/buildlogic/JavaBuildLogic.java"
    private static final List<String> PLUGIN_SOURCES = [
            PLUGIN_BUILD_LOGIC_SOURCE,
            "libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/buildlogic/JavaBuildExtension.java"
    ]
    private static final String PARALLEL_FORKS_PROPERTY_FRAGMENT =
            'MAX_PARALLEL_FORKS_PROPERTY = "prunus.test.maxParallelForks";'
    private static final String REPORT_VISIT_RETHROW = 'throw failure;'
    private static final String PARALLEL_FORKS_PROFILE =
            'providers.gradleProperty("prunus.test.maxParallelForks") .map(String::toInt)' +
                    ' .getOrElse(maxOf(1, Runtime.getRuntime().availableProcessors() / 2))'

    def "shared build profile for #profile occurs equally often in the repository build logic and the published plugin"() {
        given:
        def buildLogicSource = normalized([BUILD_LOGIC_SOURCE])
        def pluginSource = normalized(PLUGIN_SOURCES)

        when:
        def (buildLogicCount, pluginCount) = sharedFragmentCounts(buildLogicSource, pluginSource, fragment)

        then:
        assertSharedFragment(buildLogicCount, pluginCount, fragment)

        where:
        profile                        | fragment
        'compiler diagnostics'         | literal('List.of("-parameters", "-Xlint:all,-serial,-processing,-classfile,-this-escape", "-Werror");')
        'Javadoc diagnostics'          | literal('options.addBooleanOption("Xdoclint:all,-missing", true);')
        'test log events'              | literal('List.of(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED);')
        'test exception details'       | literal('testLogging.setExceptionFormat(TestExceptionFormat.FULL);')
        'JUnit Platform'               | literal('test.useJUnitPlatform();')
        'fork override'                | literal(PARALLEL_FORKS_PROPERTY_FRAGMENT)
        'lazy PIT fork input'          | literal('pitest.getThreads().convention(maxParallelForks);')
        'realized test fork input'     | literal('test.setMaxParallelForks(maxParallelForks.get());')
        'runtime classpath'            | literal('RUNTIME_CLASSPATH = "runtimeClasspath";')
        'default fork count'           | literal('Math.max(1, Runtime.getRuntime().availableProcessors() / 2)')
        'instruction coverage'         | literal('new CoverageRuleSpec("INSTRUCTION", ')
        'line coverage'                | literal('new CoverageRuleSpec("LINE", ')
        'branch coverage'              | literal('new CoverageRuleSpec("BRANCH", ')
        'coverage ratio'               | literal('limit.setValue("COVEREDRATIO");')
        'Java formatting'              | literal('javaExtension.target("src/**/*.java"); javaExtension.targetExclude("**/build/generated/**/*.java");' +
                        ' javaExtension.palantirJavaFormat(); javaExtension.removeUnusedImports(); javaExtension.importOrder();' +
                        ' javaExtension.trimTrailingWhitespace(); javaExtension.endWithNewline();')
        'Groovy formatting'            | literal('groovyExtension.target("src/**/*.groovy"); groovyExtension.targetExclude("**/build/generated/**/*.groovy");' +
                        ' groovyExtension.importOrder(); groovyExtension.removeSemicolons(); groovyExtension.trimTrailingWhitespace();' +
                        ' groovyExtension.leadingTabsToSpaces(4); groovyExtension.endWithNewline();')
        'Gradle script formatting'     | literal('kotlinGradleExtension.target("**/*.gradle.kts"); kotlinGradleExtension.targetExclude("**/build/**");' +
                        ' kotlinGradleExtension.trimTrailingWhitespace(); kotlinGradleExtension.endWithNewline();')
        'nullness checks'              | literal('errorProne.error("NullAway"); errorProne.option("NullAway:OnlyNullMarked", "true");' +
                        ' errorProne.option("NullAway:JSpecifyMode", "true");')
        'explicit null marking'        | literal('errorProne.error("RequireExplicitNullMarking");')
        'mutation reports'             | literal('pitest.getOutputFormats().set(List.of("XML", "HTML")); pitest.getFailWhenNoMutations().set(false);' +
                        ' pitest.getJvmArgs().add("--add-opens=java.base/java.lang=ALL-UNNAMED");')
        'Java version'                 | '\\b(?:DEFAULT_)?JAVA_VERSION = 25;'
        'coverage threshold'           | '\\b(?:DEFAULT_)?COVERAGE_THRESHOLD = 0\\.9;'
        'mutation threshold'           | '\\b(?:DEFAULT_)?MUTATION_THRESHOLD = 70;'
    }

    def "locale report fragment for #setting occurs equally often in the repository build logic and the published plugin"() {
        given:
        def buildLogicSource = normalized([BUILD_LOGIC_LOCALE_REPORTS_SOURCE])
        def pluginSource = normalized([PLUGIN_LOCALE_REPORTS_SOURCE])
        def pattern = literal(fragment)

        when:
        def (buildLogicCount, pluginCount) = sharedFragmentCounts(buildLogicSource, pluginSource, pattern)

        then:
        assertSharedFragment(buildLogicCount, pluginCount, pattern)

        where:
        setting                        | fragment
        'file-name encoding'           | 'project.getProviders().systemProperty("sun.jnu.encoding").getOrElse(StandardCharsets.UTF_8.name());'
        'UTF-8 early return'           | 'if (Charset.forName(encoding).equals(StandardCharsets.UTF_8)) { return; }'
        'HTML and JUnit XML policy'    | 'tasks.withType(Test.class).configureEach(test -> { var reports = test.getReports();' +
                ' reports.getHtml().getRequired().set(false); reports.getJunitXml().getRequired().set(true); });'
        'clean pre-delete'             | 'clean.doFirst("Remove old test reports", task -> removeReports(buildDirectory, reportDirectory));'
        'report path containment'      | 'if (!reportPath.startsWith(build) || reportPath.equals(build)) { return; }'
        'symlinked report ancestor'    | 'for (var parent = reportPath.getParent(); parent != null && parent.startsWith(build);' +
                ' parent = parent.getParent()) { if (Files.isSymbolicLink(parent)) { return; }'
        'missing report path'          | 'if (Files.notExists(reportPath, NOFOLLOW_LINKS)) { return; }'
        'report tree walk'             | 'Files.walkFileTree(reportPath, new SimpleFileVisitor<Path>() {'
        'report tree visit rethrow'    | 'if (failure != null) { ' + REPORT_VISIT_RETHROW + ' }'
    }

    def "shared build profile names the mismatch when the plugin changes its parallel-forks property"(
            @TempDir File temporaryDirectory) {
        given:
        def root = repositoryRoot()
        def original = new File(root, PLUGIN_BUILD_LOGIC_SOURCE)
        def copy = new File(temporaryDirectory, original.name)
        copy.setText(original.getText('UTF-8').replace(PARALLEL_FORKS_PROPERTY_FRAGMENT,
                'MAX_PARALLEL_FORKS_PROPERTY = "prunus.test.changedParallelForks";'), 'UTF-8')
        def pluginFiles = PLUGIN_SOURCES.collect { path ->
            path == PLUGIN_BUILD_LOGIC_SOURCE ? copy : new File(root, path)
        }
        def fragment = literal(PARALLEL_FORKS_PROPERTY_FRAGMENT)
        def (buildLogicCount, pluginCount) = sharedFragmentCounts(
                normalized([BUILD_LOGIC_SOURCE]), normalizedFiles(pluginFiles), fragment)

        when:
        assertSharedFragment(buildLogicCount, pluginCount, fragment)

        then:
        def mismatch = thrown(AssertionError)
        mismatch.message.readLines().contains("Published plugin mismatch for ${fragment} (expected 1, found 0)".toString())
    }

    def "locale report parity names the mismatch when the plugin omits the report tree visit rethrow"(
            @TempDir File temporaryDirectory) {
        given:
        def original = new File(repositoryRoot(), PLUGIN_LOCALE_REPORTS_SOURCE)
        def copy = new File(temporaryDirectory, original.name)
        copy.setText(original.getText('UTF-8').replace(REPORT_VISIT_RETHROW, ''), 'UTF-8')
        def fragment = literal('if (failure != null) { ' + REPORT_VISIT_RETHROW + ' }')
        def (buildLogicCount, pluginCount) = sharedFragmentCounts(
                normalized([BUILD_LOGIC_LOCALE_REPORTS_SOURCE]), normalizedFiles([copy]), fragment)

        when:
        assertSharedFragment(buildLogicCount, pluginCount, fragment)

        then:
        def mismatch = thrown(AssertionError)
        mismatch.message.readLines().contains("Published plugin mismatch for ${fragment} (expected 1, found 0)".toString())
    }

    def "shared build profile names the missing fragment when repository build logic omits its parallel-forks property"(
            @TempDir File temporaryDirectory) {
        given:
        def original = new File(repositoryRoot(), BUILD_LOGIC_SOURCE)
        def copy = new File(temporaryDirectory, original.name)
        copy.setText(original.getText('UTF-8').replace(PARALLEL_FORKS_PROPERTY_FRAGMENT, ''), 'UTF-8')
        def fragment = literal(PARALLEL_FORKS_PROPERTY_FRAGMENT)
        def (buildLogicCount, pluginCount) = sharedFragmentCounts(
                normalizedFiles([copy]), normalized(PLUGIN_SOURCES), fragment)

        when:
        assertSharedFragment(buildLogicCount, pluginCount, fragment)

        then:
        def mismatch = thrown(AssertionError)
        mismatch.message.readLines().contains("Repository build logic is missing shared fragment ${fragment}".toString())
    }

    def "#script has exactly one occurrence of the shared profile setting for #setting"() {
        given:
        def source = normalized([script])

        when:
        def count = occurrences(source, literal(fragment))

        then:
        count == 1

        where:
        script             | setting                       || fragment
        BUILD_LOGIC_SCRIPT | 'parallel fork calculation'   || 'val testParallelForks = ' + PARALLEL_FORKS_PROFILE
        FOUNDATION_SCRIPT  | 'parallel fork calculation'   || 'val maxParallelForks = ' + PARALLEL_FORKS_PROFILE
        BUILD_LOGIC_SCRIPT | 'JUnit and parallel forks'    || 'tasks.withType<Test>().configureEach { useJUnitPlatform() maxParallelForks = testParallelForks '
        FOUNDATION_SCRIPT  | 'JUnit and parallel forks'    || 'tasks.withType<Test>().configureEach { useJUnitPlatform() this.maxParallelForks = maxParallelForks '
        BUILD_LOGIC_SCRIPT | 'logging events and format'   || 'testLogging { events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED) exceptionFormat = TestExceptionFormat.FULL }'
        BUILD_LOGIC_SCRIPT | 'strict Groovy pin'           || 'testImplementation(libs.groovy.core) { version { strictly(libs.versions.groovy.get()) } }'
        BUILD_LOGIC_SCRIPT | 'Gradle Groovy selection'     || 'val groovyCoreJarName = Regex("""groovy-[0-9].*\\.jar""")'
        BUILD_LOGIC_SCRIPT | 'Gradle Groovy classpath'     || 'val gradleGroovyCore = configurations.detachedConfiguration(dependencies.localGroovy()) .filter { groovyCoreJarName.matches(it.name) } sourceSets.named("test") { compileClasspath -= gradleGroovyCore runtimeClasspath -= gradleGroovyCore }'
    }

    private static String literal(String fragment) {
        Pattern.quote(fragment)
    }

    private static List<Integer> sharedFragmentCounts(String buildLogicSource, String pluginSource, String fragment) {
        [occurrences(buildLogicSource, fragment), occurrences(pluginSource, fragment)]
    }

    private static void assertSharedFragment(int buildLogicCount, int pluginCount, String fragment) {
        assert buildLogicCount > 0 : "Repository build logic is missing shared fragment ${fragment}"
        assert pluginCount == buildLogicCount :
                "Published plugin mismatch for ${fragment} (expected ${buildLogicCount}, found ${pluginCount})"
    }

    private static int occurrences(String source, String fragment) {
        def matcher = Pattern.compile(fragment).matcher(source)
        int count = 0
        while (matcher.find()) {
            count++
        }
        return count
    }

    private static String normalized(List<String> repositoryPaths) {
        def root = repositoryRoot()
        normalizedFiles(repositoryPaths.collect { new File(root, it) })
    }

    private static String normalizedFiles(List<File> sources) {
        sources.collect { it.getText("UTF-8") }
                .join("\n")
                .replaceAll(/\s+/, " ")
    }

    private static File repositoryRoot() {
        File current = new File(System.getProperty("user.dir")).canonicalFile
        while (current != null && !new File(current, "settings.gradle.kts").exists()) {
            current = current.parentFile
        }
        assert current != null: "repo root (settings.gradle.kts) not found from user.dir"
        current
    }

    def "Published PublicationRule switches default on and can be disabled independently"() {
        given:
        def project = org.gradle.testfixtures.ProjectBuilder.builder().build()
        def extension = project.objects.newInstance(org.libprunus.core.plugin.PrunusExtension)
        when:
        def states = ['release-artifact-data', 'production-static-state', 'array-signature-boundary', 'json-entry-visibility', 'production-fixture-references'].collectEntries { id ->
            def getter = 'get' + id.split('-').collect { it.capitalize() }.join('') + 'Enabled'
            [(id): extension."${getter}"().get()]
        }
        extension.getReleaseArtifactDataEnabled().set(false)
        then:
        states.values().every { it }
        !extension.guardEnabled('release-artifact-data')
        extension.guardEnabled('production-fixture-references')
    }

    def "A disabled selected rule adds no verifier and an enabled selection reaches the check task"(@TempDir File root) {
        given:
        def project = org.gradle.testfixtures.ProjectBuilder.builder().withProjectDir(root).build()
        project.pluginManager.apply('java')
        def directory = root.toPath().resolve('config/build-guards')
        java.nio.file.Files.createDirectories(directory)
        org.libprunus.buildguard.report.GuardReportJson.write(directory.resolve('module.json'), [
            schemaVersion: 1, module: ':', moduleRole: 'JAVA_LIBRARY', enabledRules: ['production-static-state'],
            partitions: [], taskRoles: [:]])
        when:
        org.libprunus.buildguard.wiring.ModuleGuardHost.install(project, { false })
        then:
        !project.tasks.names.contains('verifyBuildGuards')
        when:
        org.libprunus.buildguard.wiring.ModuleGuardHost.install(project, { true })
        def check = project.tasks.named('check').get()
        def verify = project.tasks.named('verifyBuildGuards').get()
        then:
        check.taskDependencies.getDependencies(check).contains(verify)
        verify.taskDependencies.getDependencies(verify)*.name == ['settleBuildGuardRules']
    }

    def "The repository and published plugin entries install the shared guard host"() {
        given:
        def root = repositoryRoot()
        when:
        def entries = ['build-logic/src/main/java/org/libprunus/buildlogic/BuildLogicPlugin.java',
            'libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/LibprunusCorePlugin.java'].collect {
            new File(root, it).text
        }
        then:
        entries.every { it.count('ModuleGuardHost.install(') == 1 }
    }
}
