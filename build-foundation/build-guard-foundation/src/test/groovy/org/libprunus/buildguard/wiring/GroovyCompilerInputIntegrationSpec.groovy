package org.libprunus.buildguard.wiring

import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.CompilerFacts
import spock.lang.Specification
import spock.lang.TempDir

class GroovyCompilerInputIntegrationSpec extends Specification {
    @TempDir Path project

    private static final String SPEC_PATH = 'src/test/groovy/sample/ClockSpec.groovy'
    private static final String SPEC_HEADER = '''\
        package sample

        import spock.lang.Specification

        enum Direction { NORTH, SOUTH }

        class ClockSpec extends Specification {
        '''.stripIndent()

    def 'a Spock specification reading the clock and an enum switch with a default fail the guard build with both findings'() {
        given:
        setupProject(SPEC_HEADER + '''\
            def 'reads the wall clock'() {
                when:
                def now = System.currentTimeMillis()

                then:
                now > 0
            }

            static String describe(Direction direction) {
                switch (direction) {
                    case Direction.NORTH: return 'north'
                    default: return 'other'
                }
            }
        }
        '''.stripIndent())

        when:
        def result = runner().buildAndFail()
        def findings = findings()

        then:
        def determinism = findings['test-determinism']
        def branches = findings['closed-branch']
        verifyAll {
            result.task(':settleBuildGuardRules').outcome == TaskOutcome.FAILED
            determinism*.symbol*.canonicalKey == [SPEC_PATH]
            determinism*.position*.line == [10]
            determinism*.message == ['Call violates the declared construction or test contract.']
            branches*.message.sort() == ['Closed dispatch has a default', 'Missing Groovy branches [SOUTH]']
            branches*.position*.line == [17, 17]
        }
    }

    def 'the same specification without the clock and with a default free exhaustive switch passes the guard build'() {
        given:
        setupProject(SPEC_HEADER + '''\
            def 'adds'() {
                expect:
                1 + 1 == 2
            }

            static String describe(Direction direction) {
                switch (direction) {
                    case Direction.NORTH: return 'north'
                    case Direction.SOUTH: return 'south'
                }
                'none'
            }
        }
        '''.stripIndent())

        when:
        def result = runner().build()

        then:
        verifyAll {
            result.task(':verifyBuildGuards').outcome == TaskOutcome.SUCCESS
            result.task(':compileTestGroovy').outcome == TaskOutcome.SUCCESS
            findings().keySet() == ['closed-branch', 'test-determinism'] as Set
            findings().values().every { it.isEmpty() }
            Files.exists(project.resolve("build/build-guards/fragments/TEST/TEST/compileTestGroovy/groovyc.json"))
        }
    }

    private Map findings() {
        def report = GuardReportJson.read(project.resolve('build/build-guards/settlement/module.json'))
        report.ruleResults.collectEntries { [(it.ruleId): it.findings] }
    }

    private GradleRunner runner() {
        GradleRunner.create().withDebug(true).withProjectDir(project.toFile())
            .withArguments('verifyBuildGuards', '--offline', '--console=plain')
    }

    private void setupProject(String specification) {
        def guard = guardClasspath()
        def groovyJar = location(groovy.lang.GroovyObject)
        def compileJars = [groovyJar, location(spock.lang.Specification), location(org.opentest4j.MultipleFailuresError)]
        write('settings.gradle', "rootProject.name = 'ledger'")
        write('build.gradle', """
            buildscript { dependencies { classpath files(${quoted(guard)}) } }
            plugins { id 'groovy' }
            dependencies { testImplementation files(${quoted(compileJars)}) }
            tasks.named('compileTestGroovy') { it.groovyClasspath = files(${quoted([groovyJar])}) }
            afterEvaluate { org.libprunus.buildguard.wiring.ModuleGuardHost.install(project, { true }) }
        """.stripIndent())
        write('src/test/java/sample/Marker.java', 'package sample; public class Marker {}')
        write(SPEC_PATH, specification)
        def test = [sourceSet: 'TEST', origin: 'TEST']
        def java = [input: 'JAVA_SOURCE', task: 'compileTestJava'] + test
        def groovy = [input: 'TEXT_BUILD', task: 'compileTestGroovy'] + test
        GuardReportJson.write(project.resolve('config/build-guards/module.json'), [schemaVersion: 1, module: ':',
            moduleRole: 'JAVA_LIBRARY', enabledRules: ['closed-branch', 'test-determinism'],
            partitions: [[input: 'JAVA_SOURCE', task: 'compileTestJava'] + test,
                         [input: 'TEXT_BUILD', task: 'compileTestGroovy'] + test],
            taskRoles: [compileTestJava: 'COMPILE', compileTestGroovy: 'GROOVY_COMPILE'],
            factBindings: [
                (CompilerFacts.JAVA.producerId()): [java + [schemaId: CompilerFacts.JAVA.schemaId()]],
                (CompilerFacts.GROOVY.producerId()): [groovy + [schemaId: CompilerFacts.GROOVY.schemaId()]],
                'enum-switch-missing-cases': [java + [schemaId: 'enum-switch-missing-cases/v1']],
                'test-determinism': [java, groovy].collect { it + [schemaId: 'test-determinism/v1'] }]])
    }

    // The compiler-plugin registration sits in the resources directory, apart from the classes, while a published
    // jar holds both; javac finds its plugin only where the registration and the class share one entry.
    private List<File> guardClasspath() {
        def types = [tools.jackson.databind.json.JsonMapper, tools.jackson.core.JsonToken,
            com.fasterxml.jackson.annotation.JsonProperty, com.ibm.icu.text.Normalizer2,
            com.tngtech.archunit.core.domain.JavaClass,
            org.jspecify.annotations.NullMarked]
        def services = ModuleGuardHost.classLoader.getResources('META-INF/services/' + ModuleGuardHost.InputAdapter.name)
            .collect { servicesRoot(it) }
        def merged = project.resolve('guard-classes')
        ([location(ModuleGuardHost)] + services).unique().each { root ->
            if (root.directory) {
                copyTree(root.toPath(), merged)
            } else {
                throw new IllegalStateException("Expected the guard to run from directories: ${root}")
            }
        }
        (types.collect { location(it) } + [merged.toFile()]).unique()
    }

    private static void copyTree(Path from, Path to) {
        Files.walk(from).withCloseable { paths ->
            paths.each { source ->
                def target = to.resolve(from.relativize(source).toString())
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private static File servicesRoot(URL service) {
        if (service.protocol == 'jar') {
            return new File(new URI(service.file.substring(0, service.file.indexOf('!'))))
        }
        new File(service.toURI()).parentFile.parentFile.parentFile
    }

    private static File location(Class type) {
        new File(type.protectionDomain.codeSource.location.toURI())
    }

    private static String quoted(List<File> files) {
        files.collect { "'" + it.absolutePath.replace('\\', '\\\\').replace("'", "\\'") + "'" }.join(', ')
    }

    private void write(String name, String text) {
        def file = project.resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }
}
