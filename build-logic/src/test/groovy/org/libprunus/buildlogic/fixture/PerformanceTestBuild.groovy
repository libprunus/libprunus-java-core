package org.libprunus.buildlogic.fixture

import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner

final class PerformanceTestBuild {

    static final String ORDINARY_SPEC = 'OrdinarySpec'
    static final String ROOT_SPEC = 'RootSpec'
    static final String MEASUREMENT_SPEC = 'MeasurementSpec'
    static final String MEASUREMENT_RESOURCE = 'measurement-witness.txt'
    private static final String INCLUDED_BUILD = 'build-logic'
    private static final String INCLUDED_PROJECT = 'build-guard-foundation'
    private static final String INCLUDED_PROJECT_PATH = "$INCLUDED_BUILD/$INCLUDED_PROJECT"
    static final String INCLUDED_ROOT_TEST = ":$INCLUDED_BUILD:test"
    static final String INCLUDED_PROJECT_CHECK = ":$INCLUDED_BUILD:$INCLUDED_PROJECT:check"
    static final String INCLUDED_PROJECT_TEST = ":$INCLUDED_BUILD:$INCLUDED_PROJECT:test"
    static final String INCLUDED_PITEST = ":$INCLUDED_BUILD:$INCLUDED_PROJECT:pitest"
    static final String STALL_WORKER = 'test-worker'
    static final String SHORT_TIMEOUT_PROPERTY = 'shortTimeoutSeconds'
    private static final String WITNESSES = 'witnesses'
    private static final String STALL_READY_FILE = 'forks-ready.txt'
    private static final String STALL_READY_PROPERTY = 'fixture.stall.ready'
    private static final String STALL_FALLBACK_PROPERTY = 'fixture.stall.fallbackSeconds'
    private static final String STALL_SPEC = 'StalledMeasurementSpec'

    private static final String ORDINARY_TEST_CONFIGURATION = '''
        dependencies {
            testImplementation libs.groovy.core
            testImplementation libs.spock.core
            testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
        }

        tasks.named('test', Test) { useJUnitPlatform() }
    '''.stripIndent()

    private final Path directory
    private final Path testKitDirectory

    PerformanceTestBuild(Path directory, Path testKitDirectory) {
        this.directory = directory
        this.testKitDirectory = testKitDirectory
        write('settings.gradle', TestKitBuild.settings('measurement-build'))
        write('gradle/libs.versions.toml', TestKitBuild.versionCatalog())
        write('build.gradle', '''
            plugins {
                id 'org.libprunus.build-logic' apply false
            }

            subprojects {
                tasks.withType(Test).configureEach {
                    maxParallelForks = 2
                    forkEvery = 1
                }
            }
        ''')
    }

    void ordinaryTestInRoot() {
        append('build.gradle', '''
            def rootTestDependencies = configurations.dependencyScope('rootTestDependencies')
            def rootTestClasspath = configurations.resolvable('rootTestClasspath') {
                extendsFrom(rootTestDependencies.get())
            }
            dependencies {
                add('rootTestDependencies', libs.groovy.core)
                add('rootTestDependencies', libs.spock.core)
                add('rootTestDependencies', 'org.junit.platform:junit-platform-launcher')
            }
            def compileRootTest = tasks.register('compileTestGroovy', GroovyCompile) {
                source = fileTree('src/test/groovy')
                classpath = rootTestClasspath.get()
                groovyClasspath = rootTestClasspath.get()
                destinationDirectory = layout.buildDirectory.dir('classes/groovy/test')
                sourceCompatibility = JavaVersion.current().toString()
                targetCompatibility = sourceCompatibility
            }
            def rootTest = tasks.register('test', Test) {
                testClassesDirs = files(compileRootTest.flatMap { it.destinationDirectory })
                classpath = testClassesDirs + rootTestClasspath.get()
                binaryResultsDirectory = layout.buildDirectory.dir('test-results/test/binary')
                reports.junitXml.outputLocation = layout.buildDirectory.dir('test-results/test')
                reports.html.outputLocation = layout.buildDirectory.dir('reports/tests/test')
                useJUnitPlatform()
            }
            tasks.register('build') { dependsOn(rootTest) }
            gradle.taskGraph.whenReady { graph ->
                def missingRootPredecessor = graph.allTasks.findAll { task ->
                    task.name == 'performanceTest' && !task.mustRunAfter.getDependencies(task).contains(rootTest.get())
                }
                file('missing-root-test-predecessors.txt').text = missingRootPredecessor*.path.join(System.lineSeparator())
            }
        ''')
        witness('.', 'test', ROOT_SPEC)
    }

    void measurementProject(String name) {
        jvmProject(name, "id 'org.libprunus.performance-test'")
        measurementWitness(name)
    }

    void reversePluginOrderProject(String name) {
        buildLogicProject(name, '''
            plugins {
                id 'org.libprunus.performance-test'
            }
            testing.suites.named('performanceTest').get().targets.each { it.testTask.get() }
            apply plugin: 'org.libprunus.build-logic'
        ''')
        witness(name, 'test', ORDINARY_SPEC)
        measurementWitness(name)
    }

    void buildLogicMeasurementProject(String name) {
        buildLogicProject(name, '''
            plugins {
                id 'org.libprunus.build-logic'
                id 'org.libprunus.performance-test'
            }
        ''')
    }

    private void buildLogicProject(String name, String pluginScript) {
        def bom = 'libprunus-bom'
        append('settings.gradle', "include '$name', '$bom'\n")
        write("$bom/build.gradle", "plugins { id 'java-platform' }\n")
        write("$name/build.gradle", pluginScript.stripIndent() + TestKitBuild.BUILD_LOGIC_COMPILER_SETUP)
    }

    void stalledMeasurementProject(String name) {
        def bom = 'libprunus-bom'
        append('settings.gradle', "include '$name', '$bom'\n")
        write("$bom/build.gradle", "plugins { id 'java-platform' }\n")
        write("$name/build.gradle", STALLED_BUILD_SCRIPT + TestKitBuild.BUILD_LOGIC_COMPILER_SETUP)
        write("$name/src/performanceTest/groovy/fixture/${STALL_SPEC}.groovy", STALLED_SPEC)
    }

    Path stallReadyFile(String project) {
        path("$project/build/$STALL_READY_FILE")
    }

    static String configuredValue(BuildResult result, String key) {
        def prefix = "Configured $key = "
        def matches = result.output.readLines().findAll { it.startsWith(prefix) }
        assert matches.size() == 1: "Expected one fixture snapshot for $key, got ${matches.size()}"
        matches.first().substring(prefix.length())
    }

    private void measurementWitness(String name) {
        witness(name, 'performanceTest', MEASUREMENT_SPEC)
        write("$name/src/performanceTest/resources/$MEASUREMENT_RESOURCE", 'measurement resource\n')
    }

    void ordinaryProjectWithFunctionalTest(String name) {
        jvmProject(name, '')
        append("$name/build.gradle", '''
            def functionalTest = tasks.register('functionalTest', Test) {
                testClassesDirs = sourceSets.test.output.classesDirs
                classpath = sourceSets.test.runtimeClasspath
                useJUnitPlatform()
            }
            tasks.named('check') { dependsOn(functionalTest) }
        ''')
    }

    private void jvmProject(String name, String convention) {
        append('settings.gradle', "include '$name'\n")
        write("$name/build.gradle", jvmBuildScript(convention))
        write("$name/src/main/java/fixture/Counter.java", '''
            package fixture;

            public final class Counter {
                public static int increment(int value) {
                    return value + 1;
                }
            }
        ''')
        witness(name, 'test', ORDINARY_SPEC, 'Counter.increment(4) == 5')
    }

    void witness(String project, String suite, String name, String condition = 'Files.readAllLines(marker).contains(worker)') {
        Files.createDirectories(witnessPath(project, name).parent)
        write("$project/src/$suite/groovy/fixture/${name}.groovy", """
            package fixture

            import java.nio.file.Files
            import java.nio.file.Path
            import java.nio.file.StandardOpenOption
            import spock.lang.Specification

            class $name extends Specification {
                def "executes the $name witness"() {
                    when:
                    def worker = System.getProperty('org.gradle.test.worker', 'pitest')
                    def marker = Path.of('$WITNESSES', '$name')
                    Files.writeString(marker, worker + '\\n', StandardOpenOption.CREATE, StandardOpenOption.APPEND)

                    then:
                    $condition
                }
            }
        """)
    }

    void forceFreshMeasurementWorkers(String project) {
        append("$project/build.gradle", "tasks.named('performanceTest', Test) { forkEvery = 1 }\n")
    }

    void pitest(String project, boolean includeMeasurementOutput = false) {
        append("$project/build.gradle", '''
            apply plugin: info.solidsoft.gradle.pitest.PitestPlugin
            pitest {
                pitestVersion.set(libs.versions.pitest.core)
                junit5PluginVersion.set(libs.versions.pitest.junit5)
                targetClasses.set(['fixture.Counter'])
                targetTests.set(['fixture.*Spec'])
                threads.set(1)
                mutationThreshold.set(100)
            }
            tasks.named('pitest') { mustRunAfter(tasks.named('test')) }
            tasks.named('check') { dependsOn(tasks.named('pitest')) }
        ''')
        if (includeMeasurementOutput) {
            append("$project/build.gradle", "pitest.testSourceSets.add(sourceSets.named('performanceTest'))\n")
        }
    }

    void includedCheck() {
        includeBuildLogic()
        append('build.gradle', """
            def buildLogic = gradle.includedBuild('$INCLUDED_BUILD')
            def includedVerification = [buildLogic.task(':test'), buildLogic.task(':$INCLUDED_PROJECT:check')]
            def rootVerification = tasks.register('rootVerification')
            tasks.register('check') {
                dependsOn(includedVerification)
                dependsOn(rootVerification)
            }
            subprojects { candidate ->
                candidate.pluginManager.withPlugin('org.libprunus.performance-test') {
                    candidate.tasks.withType(Test).named({ it == 'performanceTest' } as org.gradle.api.specs.Spec).configureEach {
                        dependsOn(includedVerification)
                    }
                }
            }
        """)
    }

    void failIncludedRootTest() {
        append("$INCLUDED_BUILD/build.gradle", """
            tasks.named('test') {
                doLast { throw new GradleException('Included root test failed') }
            }
        """)
    }

    void emptyRootCheck() {
        includeBuildLogic()
        append('build.gradle', "tasks.register('check')\n")
    }

    private void includeBuildLogic() {
        write('settings.gradle', "pluginManagement { includeBuild '$INCLUDED_BUILD' }\n" +
            Files.readString(path('settings.gradle')))
        write("$INCLUDED_BUILD/settings.gradle", TestKitBuild.settings(INCLUDED_BUILD) + "include '$INCLUDED_PROJECT'\n")
        write("$INCLUDED_BUILD/gradle/libs.versions.toml", TestKitBuild.versionCatalog())
        write("$INCLUDED_BUILD/build.gradle", """
            tasks.register('test') {
                doLast { }
            }
        """)
        write("$INCLUDED_PROJECT_PATH/build.gradle", "plugins { id 'base' }\n")
    }

    void includedTestAndPitest() {
        append("$INCLUDED_PROJECT_PATH/build.gradle", "apply plugin: 'groovy'\n" + ORDINARY_TEST_CONFIGURATION + '''
            def pitest = tasks.register('pitest') {
                doLast {
                    layout.projectDirectory.file('pitest-witness.txt').asFile.text = 'completed'
                }
            }
            tasks.named('check') { dependsOn(pitest) }
        ''')
        witness(INCLUDED_PROJECT_PATH, 'test', 'IncludedSpec')
    }

    void recordTaskEvents() {
        TestKitBuild.recordTaskEvents(directory)
    }

    Map<String, List<Long>> taskTimes() {
        TestKitBuild.taskTimes(directory)
    }

    GradleRunner runner(String... arguments) {
        TestKitBuild.runner(directory, testKitDirectory, arguments)
    }

    Path path(String relative) {
        directory.resolve(relative)
    }

    Path witnessPath(String project, String name) {
        path("$project/$WITNESSES/$name")
    }

    private static final String STALLED_BUILD_SCRIPT = '''
        plugins {
            id 'org.libprunus.build-logic'
            id 'org.libprunus.performance-test'
        }

        [tasks.named('test', Test).get(), tasks.named('performanceTest', Test).get()].each { task ->
            println "Configured timeout ${task.path} = ${task.timeout.getOrNull()}"
            println "Configured forks ${task.path} = ${task.maxParallelForks}/${task.forkEvery}"
        }

        def shortTimeout = providers.gradleProperty('@SHORT_TIMEOUT_PROPERTY@').getOrNull()
        if (shortTimeout != null) {
            def measurement = tasks.named('performanceTest', Test).get()
            measurement.timeout.set(java.time.Duration.ofSeconds(shortTimeout.toLong()))
            measurement.systemProperty('@STALL_READY_PROPERTY@', layout.buildDirectory.file('@STALL_READY_FILE@').get().asFile.absolutePath)
            measurement.systemProperty('@STALL_FALLBACK_PROPERTY@', '@STALL_FALLBACK_SECONDS@')
        }
    '''.stripIndent()
        .replace('@SHORT_TIMEOUT_PROPERTY@', SHORT_TIMEOUT_PROPERTY)
        .replace('@STALL_READY_PROPERTY@', STALL_READY_PROPERTY)
        .replace('@STALL_READY_FILE@', STALL_READY_FILE)
        .replace('@STALL_FALLBACK_PROPERTY@', STALL_FALLBACK_PROPERTY)
        .replace('@STALL_FALLBACK_SECONDS@', TaskTimeoutForks.LATCH_FALLBACK.toSeconds().toString())

    private static final String STALLED_SPEC = '''
        package fixture

        import java.nio.file.Files
        import java.nio.file.Path
        import java.nio.file.StandardCopyOption
        import java.util.concurrent.CountDownLatch
        import java.util.concurrent.TimeUnit
        import spock.lang.Specification

        class @STALL_SPEC@ extends Specification {
            def "stalls until its task deadline"() {
                given:
                def self = ProcessHandle.current()
                def ready = Path.of(System.getProperty('@STALL_READY_PROPERTY@'))
                def pending = Files.createTempFile(ready.parent, 'forks-', '.pending')
                Files.write(pending, ["@STALL_WORKER@ ${self.pid()} ${self.info().startInstant().orElseThrow()}".toString()])
                Files.move(pending, ready, StandardCopyOption.ATOMIC_MOVE)
                new CountDownLatch(1).await(Long.getLong('@STALL_FALLBACK_PROPERTY@'), TimeUnit.SECONDS)

                expect:
                false
            }
        }
    '''.stripIndent()
        .replace('@STALL_SPEC@', STALL_SPEC)
        .replace('@STALL_READY_PROPERTY@', STALL_READY_PROPERTY)
        .replace('@STALL_WORKER@', STALL_WORKER)
        .replace('@STALL_FALLBACK_PROPERTY@', STALL_FALLBACK_PROPERTY)

    private static String jvmBuildScript(String convention) {
        """
            plugins {
                id 'groovy'
                $convention
            }

        """.stripIndent() + ORDINARY_TEST_CONFIGURATION
    }

    private void write(String relative, String content) {
        def target = path(relative)
        Files.createDirectories(target.parent)
        Files.writeString(target, content.stripIndent())
    }

    private void append(String relative, String content) {
        path(relative).toFile().append(content.stripIndent(), 'UTF-8')
    }
}
