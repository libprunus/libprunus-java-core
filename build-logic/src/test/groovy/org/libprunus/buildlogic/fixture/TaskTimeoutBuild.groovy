package org.libprunus.buildlogic.fixture

import static org.libprunus.buildlogic.fixture.TaskTimeoutForks.SHORT_TIMEOUT

import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner

final class TaskTimeoutBuild {
    static final String CUSTOM_TEST = 'functionalTest'
    static final String PITEST = 'pitest'
    static final String TEST_FEATURE = 'increments the counter'
    static final String SPEC_CLASS = 'fixture.CounterSpec'
    static final String COUNTER_CLASS = 'fixture.Counter'
    static final String TEST_WORKER = 'test-worker'
    static final String PIT_MINION = 'pit-minion'
    static final String PIT_MAIN = 'pit-main'
    static final String SUCCESS_MARKER = 'completed'
    static final String ABSENT_TIMEOUT = 'absent'

    private static final String PROJECT = 'subject'
    private static final String READY_FILE = 'forks-ready.txt'
    private static final String SUCCESS_FILE = 'completed.txt'
    private static final String READY_PROPERTY = 'fixture.timeout.ready'
    private static final String FALLBACK_PROPERTY = 'fixture.timeout.fallbackSeconds'

    private final Path directory
    private final Path testKitDirectory

    TaskTimeoutBuild(Path directory, Path testKitDirectory) {
        this.directory = directory
        this.testKitDirectory = testKitDirectory
        write('settings.gradle', TestKitBuild.settings('task-deadlines') + "include '$PROJECT', 'libprunus-bom'\n")
        write('gradle/libs.versions.toml', TestKitBuild.versionCatalog())
        write('build.gradle', "plugins { id 'base' }\n")
        write('libprunus-bom/build.gradle', "plugins { id 'java-platform' }\n")
        write("$PROJECT/build.gradle", BUILD_SCRIPT)
        write("$PROJECT/src/main/java/fixture/Counter.java", '''
            package fixture;

            public final class Counter {
                public static int increment(int value) {
                    return value + 1;
                }
            }
        ''')
        write("$PROJECT/src/test/groovy/fixture/CounterSpec.groovy", COUNTER_SPEC)
    }

    static String taskPath(String task) {
        ":$PROJECT:$task"
    }

    GradleRunner runner(String task, String scenario, boolean hang = false) {
        def arguments = [taskPath('markSuccess'), "-PobservedTask=$task", "-Pscenario=$scenario",
            '-Pprunus.test.maxParallelForks=2']
        if (hang) {
            arguments.add("-PshortTimeoutSeconds=${SHORT_TIMEOUT.toSeconds()}")
        }
        TestKitBuild.runner(directory, testKitDirectory, arguments as String[])
    }

    Path outputs(String scenario) {
        directory.resolve("$PROJECT/build/$scenario")
    }

    Path readyFile(String scenario) {
        outputs(scenario).resolve(READY_FILE)
    }

    Path successFile(String scenario) {
        outputs(scenario).resolve(SUCCESS_FILE)
    }

    static String configuredTimeout(BuildResult result, String task) {
        readSnapshot(result, "Configured timeout ${taskPath(task)}")
    }

    private static String readSnapshot(BuildResult result, String key) {
        def prefix = "$key = "
        def matches = result.output.readLines().findAll { it.startsWith(prefix) }
        assert matches.size() == 1: "Expected one fixture snapshot for $key, got ${matches.size()}"
        matches.first().substring(prefix.length())
    }

    private void write(String relative, String content) {
        def file = directory.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, content.stripIndent())
    }

    private static final String BUILD_SCRIPT = '''
        import java.time.Duration

        plugins {
            id 'org.libprunus.build-logic'
            id 'org.libprunus.performance-test'
        }

        layout.buildDirectory = layout.projectDirectory.dir("build/${providers.gradleProperty('scenario').get()}")
        @BUILD_LOGIC_COMPILER_SETUP@
        tasks.withType(JavaCompile).configureEach {
            options.errorprone.enabled = false
            options.annotationProcessorPath = files()
        }

        pitest {
            reportDir.set(layout.buildDirectory.dir('reports/pitest'))
            targetClasses.set(['@COUNTER_CLASS@'])
            targetTests.set(['@SPEC_CLASS@'])
            mutators.set(['MATH'])
            threads.set(1)
            timestampedReports.set(false)
        }

        tasks.register('@CUSTOM_TEST@', Test) {
            testClassesDirs = sourceSets.test.output.classesDirs
            classpath = sourceSets.test.runtimeClasspath
        }

        def selected = tasks.named(providers.gradleProperty('observedTask').get()).get()
        def measurement = tasks.named('performanceTest', Test).get()
        // Snapshot the production deadlines before the refusal overrides the selected task.
        [selected, tasks.named('test').get(), measurement].each { task ->
            println "Configured timeout ${task.path} = ${task.timeout.getOrNull() ?: '@ABSENT_TIMEOUT@'}"
        }

        def completed = layout.buildDirectory.file('@SUCCESS_FILE@')
        tasks.register('markSuccess') {
            dependsOn(selected)
            doLast { completed.get().asFile.text = '@SUCCESS_MARKER@' }
        }

        def shortTimeout = providers.gradleProperty('shortTimeoutSeconds').getOrNull()
        if (shortTimeout != null) {
            def ready = layout.buildDirectory.file('@READY_FILE@').get().asFile.absolutePath
            // The refusal needs a deadline that fires within the test case.
            selected.timeout.set(Duration.ofSeconds(shortTimeout.toLong()))
            if (selected instanceof Test) {
                selected.systemProperty('@READY_PROPERTY@', ready)
                selected.systemProperty('@FALLBACK_PROPERTY@', '@FALLBACK_SECONDS@')
            } else {
                pitest.jvmArgs.add("-D@READY_PROPERTY@=${ready}".toString())
                pitest.jvmArgs.add('-D@FALLBACK_PROPERTY@=@FALLBACK_SECONDS@')
            }
        }
    '''.stripIndent()
        .replace('@BUILD_LOGIC_COMPILER_SETUP@', TestKitBuild.BUILD_LOGIC_COMPILER_SETUP.strip())
        .replace('@COUNTER_CLASS@', COUNTER_CLASS)
        .replace('@SPEC_CLASS@', SPEC_CLASS)
        .replace('@CUSTOM_TEST@', CUSTOM_TEST)
        .replace('@SUCCESS_FILE@', SUCCESS_FILE)
        .replace('@SUCCESS_MARKER@', SUCCESS_MARKER)
        .replace('@ABSENT_TIMEOUT@', ABSENT_TIMEOUT)
        .replace('@READY_FILE@', READY_FILE)
        .replace('@READY_PROPERTY@', READY_PROPERTY)
        .replace('@FALLBACK_PROPERTY@', FALLBACK_PROPERTY)
        .replace('@FALLBACK_SECONDS@', TaskTimeoutForks.LATCH_FALLBACK.toSeconds().toString())

    private static final String COUNTER_SPEC = '''
        package fixture

        import java.nio.file.Files
        import java.nio.file.Path
        import java.nio.file.StandardCopyOption
        import java.util.concurrent.CountDownLatch
        import java.util.concurrent.TimeUnit
        import spock.lang.Specification

        class CounterSpec extends Specification {
            def "@TEST_FEATURE@"() {
                given:
                def readiness = System.getProperty('@READY_PROPERTY@')
                if (readiness != null) {
                    def self = ProcessHandle.current()
                    if (System.getProperty('org.gradle.test.worker') != null) {
                        block(Path.of(readiness), [identity('@TEST_WORKER@', self)])
                    } else if (inMutationDiscovery()) {
                        block(Path.of(readiness), [
                            identity('@PIT_MINION@', self),
                            identity('@PIT_MAIN@', self.parent().orElseThrow()),
                        ])
                    }
                }

                expect:
                Counter.increment(4) == 5
            }

            private static boolean inMutationDiscovery() {
                StackWalker.getInstance().walk { frames ->
                    frames.anyMatch { frame ->
                        frame.className == 'org.pitest.mutationtest.execute.MutationTestMinion' &&
                            frame.methodName == 'findTestsForTestClasses'
                    }
                }
            }

            private static String identity(String role, ProcessHandle process) {
                "$role ${process.pid()} ${process.info().startInstant().orElseThrow()}"
            }

            private static void block(Path ready, List<String> identities) {
                long fallback = Long.getLong('@FALLBACK_PROPERTY@')
                def latch = new CountDownLatch(1)
                def pending = Files.createTempFile(ready.parent, 'forks-', '.pending')
                Files.write(pending, identities)
                Files.move(pending, ready, StandardCopyOption.ATOMIC_MOVE)
                latch.await(fallback, TimeUnit.SECONDS)
                throw new AssertionError('Fixture wait reached its fallback')
            }
        }
    '''
        .replace('@READY_PROPERTY@', READY_PROPERTY)
        .replace('@FALLBACK_PROPERTY@', FALLBACK_PROPERTY)
        .replace('@TEST_FEATURE@', TEST_FEATURE)
        .replace('@TEST_WORKER@', TEST_WORKER)
        .replace('@PIT_MINION@', PIT_MINION)
        .replace('@PIT_MAIN@', PIT_MAIN)
}
