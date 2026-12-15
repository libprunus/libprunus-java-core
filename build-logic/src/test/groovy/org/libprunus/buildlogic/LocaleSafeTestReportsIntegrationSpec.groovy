package org.libprunus.buildlogic

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.platform.commons.JUnitException
import org.junit.platform.engine.TestEngine
import org.libprunus.buildlogic.fixture.LocaleTestBuild
import org.libprunus.buildlogic.fixture.TestKitDaemons
import org.opentest4j.AssertionFailedError
import spock.lang.Requires
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

@Requires({ os.linux })
class LocaleSafeTestReportsIntegrationSpec extends Specification {

    private static final String TEST_NAME = 'invalid field name É'
    private static final String HTML_PAGE = URI.create('/invalid-field-name-É.html').toASCIIString()

    @Shared
    @TempDir
    Path workspace

    @Shared
    private Path projectDirectory

    @Shared
    private Path testKitDirectory

    def setupSpec() {
        projectDirectory = Files.createDirectory(workspace.resolve('project'))
        testKitDirectory = Files.createDirectory(workspace.resolve('test-kit'))
        writeFixture()
    }

    def "POSIX disables HTML and keeps Unicode test names in JUnit XML"() {
        given:
        def html = projectDirectory.resolve('build/reports/tests/test')
        def xml = projectDirectory.resolve('build/test-results/test/TEST-NamesSpec.xml')

        when:
        def result = runPosix('test')

        then:
        result.output.contains('Filename encoding: US-ASCII')
        result.task(':test').outcome == TaskOutcome.SUCCESS
        Files.readString(xml).contains("name=\"${TEST_NAME}\"")
        Files.notExists(html)
    }

    def "POSIX clean removes a Unicode HTML report left by a UTF-8 test run"() {
        given:
        def html = projectDirectory.resolve('build/reports/tests/test')
        def utf8 = runUtf8Test()
        assert utf8.contains('Filename encoding: UTF-8')
        assert Files.find(html, Integer.MAX_VALUE, { path, attributes ->
            attributes.isRegularFile() && path.toUri().rawPath.endsWith(HTML_PAGE)
        }).withCloseable { pages -> pages.findAny().isPresent() }

        when:
        def result = runPosix('clean', '--configuration-cache')

        then:
        result.output.contains('Filename encoding: US-ASCII')
        result.task(':clean').outcome == TaskOutcome.SUCCESS
        Files.notExists(html)
    }

    def cleanupSpec() {
        assert TestKitDaemons.stop(testKitDirectory) == 1
    }

    private GradleRunner runner() {
        GradleRunner.create()
            .withProjectDir(projectDirectory.toFile())
            .withTestKitDir(testKitDirectory.toFile())
            .withPluginClasspath()
    }

    private BuildResult runPosix(String... arguments) {
        runner()
            .withDebug(false)
            .withEnvironment(System.getenv() + [LC_ALL: 'POSIX'])
            .withArguments(['--offline', '--console=plain'] + arguments.toList())
            .build()
    }

    private String runUtf8Test() {
        def gradleLib = Path.of(System.getenv('PRUNUS_TEST_GRADLE_HOME'), 'lib')
        def classpath = [locationOf(LocaleTestBuild), gradleLib.resolve('*'), gradleLib.resolve('plugins/*')]
            .join(File.pathSeparator)
        def command = [Path.of(System.getProperty('java.home'), 'bin', 'java').toString(),
            '-cp', classpath, LocaleTestBuild.name, projectDirectory.toString(), testKitDirectory.toString()] +
            runner().pluginClasspath.collect { it.absolutePath }
        def output = workspace.resolve('utf8-build.log')
        def launcher = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile())
        launcher.environment().put('LC_ALL', 'C.UTF-8')

        def process = launcher.start()
        try {
            assert process.waitFor(2, TimeUnit.MINUTES): Files.readString(output)
            def log = Files.readString(output)
            assert process.exitValue() == 0: log
            return log
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(15, TimeUnit.SECONDS)
            }
        }
    }

    private void writeFixture() {
        def groovy = locationOf(GroovyObject)
        def launcher = getClass().classLoader.loadClass('org.junit.platform.launcher.Launcher')
        def libraries = [groovy] + [Specification, JUnitException, TestEngine, launcher, AssertionFailedError]
            .collect { locationOf(it) }
        Files.write(projectDirectory.resolve('test-classpath.txt'), libraries*.toString())
        Files.writeString(projectDirectory.resolve('settings.gradle'), "rootProject.name = 'test-reports'\n")
        Files.writeString(projectDirectory.resolve('build.gradle'), '''
            import java.nio.charset.Charset

            plugins {
                id 'groovy'
                id 'org.libprunus.build-logic' apply false
            }
            apply plugin: org.libprunus.buildlogic.LocaleSafeTestReports

            println "Filename encoding: ${Charset.forName(System.getProperty('sun.jnu.encoding')).name()}"

            def testLibraries = file('test-classpath.txt').readLines('UTF-8').collect { file(it) }
            dependencies {
                testImplementation files(testLibraries)
            }
            tasks.named('compileTestGroovy', GroovyCompile) {
                groovyClasspath = files(testLibraries.first())
            }
            test {
                useJUnitPlatform()
            }
        '''.stripIndent())
        def tests = Files.createDirectories(projectDirectory.resolve('src/test/groovy'))
        Files.writeString(tests.resolve('NamesSpec.groovy'), '''
            import spock.lang.Specification

            class NamesSpec extends Specification {
                def "invalid field name #name"() {
                    when:
                    println "captured test output"

                    then:
                    name.codePointCount(0, name.length()) == 1

                    where:
                    name << ['É']
                }
            }
        '''.stripIndent())
    }

    private static Path locationOf(Class<?> type) {
        Path.of(type.protectionDomain.codeSource.location.toURI())
    }
}
