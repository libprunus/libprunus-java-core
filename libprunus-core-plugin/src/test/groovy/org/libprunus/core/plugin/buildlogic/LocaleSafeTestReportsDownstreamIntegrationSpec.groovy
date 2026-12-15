package org.libprunus.core.plugin.buildlogic

import static java.nio.file.LinkOption.NOFOLLOW_LINKS

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.gradle.internal.installation.CurrentGradleInstallation
import org.gradle.internal.jvm.JpmsConfiguration
import org.gradle.testkit.runner.GradleRunner
import org.junit.platform.commons.JUnitException
import org.junit.platform.engine.TestEngine
import org.libprunus.core.plugin.buildlogic.fixture.LocaleTestBuild
import org.opentest4j.AssertionFailedError
import spock.lang.Requires
import spock.lang.Specification
import spock.lang.TempDir

@Requires({ os.linux })
class LocaleSafeTestReportsDownstreamIntegrationSpec extends Specification {

    private static final String POSIX = 'POSIX'
    private static final String UTF8 = 'C.UTF-8'
    private static final String UTF8_REPORT_PAGE = 'field-name-%EF%BB%BF.html'
    private static final String TEST_NAME = 'field name \uFEFF'
    private static final String HTML_REPORT = 'reports/tests/test'
    private static final String SENTINEL_CONTENT = 'saved outside the build directory'
    private static final int LOG_TAIL_LINES = 25

    @TempDir
    Path projectDirectory

    def setup() {
        Files.createDirectory(projectDirectory.resolve('test-kit'))
        def launcherType = getClass().classLoader.loadClass('org.junit.platform.launcher.Launcher')
        def libraries = [GroovyObject, Specification, JUnitException, TestEngine, launcherType, AssertionFailedError]
            .collect { locationOf(it) }
        Files.write(projectDirectory.resolve('test-classpath.txt'), libraries*.toString())
        Files.writeString(projectDirectory.resolve('settings.gradle'), "rootProject.name = 'locale-reports-consumer'\n")
        Files.writeString(projectDirectory.resolve('build.gradle'), '''
            import java.nio.charset.Charset

            plugins {
                id 'groovy'
                id 'org.libprunus.libprunus-core-plugin'
            }

            println "Filename encoding: ${Charset.forName(System.getProperty('sun.jnu.encoding')).name()}"
            layout.buildDirectory.set(layout.projectDirectory.dir(providers.gradleProperty('fixtureBuildDir').get()))
            def reportDirectory = providers.gradleProperty('fixtureReportDir').orNull
            if (reportDirectory != null) {
                java.testReportDir.set(layout.projectDirectory.dir(reportDirectory))
            }

            configurations.configureEach {
                // The repository-free fixture cannot resolve the plugin's JSpecify dependency.
                exclude group: 'org.jspecify', module: 'jspecify'
                // The fixture supplies the launcher from the enclosing test's classpath.
                exclude group: 'org.junit.platform', module: 'junit-platform-launcher'
            }
            // Configuration cache resolves the compiler dependencies even for this Groovy-only fixture.
            configurations.errorprone.dependencies.clear()
            // Configuration cache resolves the agent configuration even when instrumentation is disabled.
            configurations.jacocoAgent.exclude group: 'org.jacoco', module: 'org.jacoco.agent'
            def testLibraries = file('test-classpath.txt').readLines('UTF-8').collect { file(it) }
            dependencies {
                testImplementation files(testLibraries)
            }
            tasks.named('compileTestGroovy', GroovyCompile) {
                groovyClasspath = files(testLibraries.first())
            }
            tasks.named('test', Test) {
                // The offline agent configuration is empty, so it cannot supply a javaagent.
                jacoco.enabled = false
            }
        '''.stripIndent())
        def tests = Files.createDirectories(projectDirectory.resolve('src/test/groovy'))
        Files.writeString(tests.resolve('NamesSpec.groovy'), '''
            import spock.lang.Specification

            class NamesSpec extends Specification {
                def "field name #name"() {
                    when:
                    println 'captured test output'

                    then:
                    name.codePointCount(0, name.length()) == 1

                    where:
                    name << ['\\uFEFF']
                }
            }
        '''.stripIndent())
    }

    def "POSIX runs a U+FEFF-named test and writes JUnit XML without HTML"() {
        given:
        def build = projectDirectory.resolve('build/posix')
        def xml = build.resolve('test-results/test/TEST-NamesSpec.xml')

        when:
        def result = runBuild(POSIX, 'test', build)

        then:
        assert result.exitCode == 0: logDiagnostic(result.log)
        def output = Files.readString(result.log)
        output.contains('Filename encoding: US-ASCII')
        Files.isRegularFile(xml) && Files.readString(xml).contains("name=\"${TEST_NAME}\"")
        Files.notExists(build.resolve(HTML_REPORT))
    }

    def "UTF-8 keeps the HTML detail page for a U+FEFF-named test"() {
        given:
        def build = projectDirectory.resolve('build/utf8')
        def html = build.resolve(HTML_REPORT)

        when:
        def result = runBuild(UTF8, 'test', build)

        then:
        assert result.exitCode == 0: logDiagnostic(result.log)
        def output = Files.readString(result.log)
        output.contains('Filename encoding: UTF-8')
        Files.isRegularFile(html.resolve('index.html'))
        hasUnicodeDetailPage(html)
    }

    def "POSIX clean succeeds and removes the stale U+FEFF HTML report, JUnit XML, and test classes"() {
        given:
        def build = projectDirectory.resolve('build/stale-report')
        def html = build.resolve(HTML_REPORT)
        def xml = build.resolve('test-results/test/TEST-NamesSpec.xml')
        def classes = build.resolve('classes/groovy/test')

        when:
        def utf8Result = runBuild(UTF8, 'test', build)

        then:
        assert utf8Result.exitCode == 0: logDiagnostic(utf8Result.log)
        def utf8Output = Files.readString(utf8Result.log)
        utf8Output.contains('Filename encoding: UTF-8')
        hasUnicodeDetailPage(html)
        Files.isRegularFile(xml)
        Files.isRegularFile(classes.resolve('NamesSpec.class'))

        when:
        def result = runBuild(POSIX, 'clean', build)

        then:
        assert result.exitCode == 0: logDiagnostic(result.log)
        def output = Files.readString(result.log)
        output.contains('Filename encoding: US-ASCII')
        Files.notExists(html)
        Files.notExists(xml)
        Files.notExists(classes)
    }

    def "POSIX clean succeeds and preserves the sentinel in a report directory outside the build directory"() {
        given:
        def build = Files.createDirectories(projectDirectory.resolve('build/outside-report'))
        def buildOutput = Files.writeString(build.resolve('output.txt'), 'generated output')
        def reports = Files.createDirectory(projectDirectory.resolve('outside-reports'))
        def sentinel = Files.writeString(reports.resolve('sentinel.txt'), SENTINEL_CONTENT)

        when:
        def result = runBuild(POSIX, 'clean', build, reports)

        then:
        assert result.exitCode == 0: logDiagnostic(result.log)
        Files.readString(result.log).contains('Filename encoding: US-ASCII')
        Files.notExists(buildOutput)
        Files.isRegularFile(sentinel) && Files.readString(sentinel) == SENTINEL_CONTENT
    }

    def "POSIX clean succeeds and preserves the outside sentinel reached through a symlinked report ancestor"() {
        given:
        def build = Files.createDirectories(projectDirectory.resolve('build/linked-report'))
        def outside = Files.createDirectory(projectDirectory.resolve('outside-reports'))
        def outsideReports = Files.createDirectories(outside.resolve('nested/tests'))
        def sentinel = Files.writeString(outsideReports.resolve('sentinel.txt'), SENTINEL_CONTENT)
        def link = Files.createSymbolicLink(build.resolve('linked-parent'), outside)
        def reports = link.resolve('nested/tests')

        when:
        def result = runBuild(POSIX, 'clean', build, reports)

        then:
        assert result.exitCode == 0: logDiagnostic(result.log)
        Files.readString(result.log).contains('Filename encoding: US-ASCII')
        Files.notExists(link, NOFOLLOW_LINKS)
        Files.isRegularFile(sentinel) && Files.readString(sentinel) == SENTINEL_CONTENT
    }

    def "POSIX clean succeeds on a project with no prior test run"() {
        given:
        def build = Files.createDirectories(projectDirectory.resolve('build/no-test-run'))
        def buildOutput = Files.writeString(build.resolve('output.txt'), 'generated output')

        when:
        def result = runBuild(POSIX, 'clean', build)

        then:
        assert result.exitCode == 0: logDiagnostic(result.log)
        Files.readString(result.log).contains('Filename encoding: US-ASCII')
        Files.notExists(buildOutput)
        Files.notExists(build.resolve(HTML_REPORT))
    }

    private static boolean hasUnicodeDetailPage(Path html) {
        Files.find(html, Integer.MAX_VALUE, { path, attributes ->
            attributes.isRegularFile() && path.toUri().rawPath.endsWith('/' + UTF8_REPORT_PAGE)
        }).withCloseable { pages -> pages.findAny().isPresent() }
    }

    private BuildResult runBuild(String locale, String task, Path build, Path reportDirectory = null) {
        def gradleLib = CurrentGradleInstallation.get().gradleHome.toPath().resolve('lib')
        def classpath = [locationOf(LocaleTestBuild), gradleLib.resolve('*'), gradleLib.resolve('plugins/*')]
            .join(File.pathSeparator)
        def pluginClasspath = GradleRunner.create().withPluginClasspath().pluginClasspath
        def java = Path.of(System.getProperty('java.home'), 'bin', 'java').toString()
        def jvmArguments = JpmsConfiguration.forDaemonProcesses(Runtime.version().feature(), true)
        def command = [java] + jvmArguments + ['-cp', classpath, LocaleTestBuild.name,
            projectDirectory.toString(), projectDirectory.resolve('test-kit').toString(),
            pluginClasspath*.absolutePath.join(File.pathSeparator), task,
            "-PfixtureBuildDir=${projectDirectory.relativize(build)}".toString()]
        if (reportDirectory != null) {
            command.add("-PfixtureReportDir=${projectDirectory.relativize(reportDirectory)}".toString())
        }
        def feature = specificationContext.currentFeature.name.replaceAll(/[^a-zA-Z0-9]+/, '-')
        def log = projectDirectory.resolve("${feature}-${locale}-${task}.log")
        def processBuilder = new ProcessBuilder(command).directory(projectDirectory.toFile())
            .redirectErrorStream(true).redirectOutput(log.toFile())
        processBuilder.environment().put('LC_ALL', locale)

        def process = processBuilder.start()
        try {
            assert process.waitFor(2, TimeUnit.MINUTES): logDiagnostic(log)
            return new BuildResult(process.exitValue(), log)
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(15, TimeUnit.SECONDS)
            }
        }
    }

    private static String logDiagnostic(Path log) {
        ([log.toString()] + Files.readAllLines(log).takeRight(LOG_TAIL_LINES)).join('\n')
    }

    private record BuildResult(int exitCode, Path log) {}

    private static Path locationOf(Class<?> type) {
        Path.of(type.protectionDomain.codeSource.location.toURI())
    }
}
