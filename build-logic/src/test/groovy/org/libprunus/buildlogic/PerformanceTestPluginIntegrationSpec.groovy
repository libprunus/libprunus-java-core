package org.libprunus.buildlogic

import static org.gradle.testkit.runner.TaskOutcome.FAILED
import static org.gradle.testkit.runner.TaskOutcome.SKIPPED
import static org.gradle.testkit.runner.TaskOutcome.SUCCESS
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.INCLUDED_PITEST
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.INCLUDED_PROJECT_CHECK
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.INCLUDED_PROJECT_TEST
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.INCLUDED_ROOT_TEST
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.MEASUREMENT_RESOURCE
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.MEASUREMENT_SPEC
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.ORDINARY_SPEC
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.ROOT_SPEC
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.SHORT_TIMEOUT_PROPERTY
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.STALL_WORKER
import static org.libprunus.buildlogic.fixture.PerformanceTestBuild.configuredValue
import static org.libprunus.buildlogic.fixture.TaskTimeoutForks.SHORT_TIMEOUT

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.testkit.runner.BuildResult
import org.libprunus.buildlogic.fixture.PerformanceTestBuild
import org.libprunus.buildlogic.fixture.TaskTimeoutForks
import org.libprunus.buildlogic.fixture.TestKitDaemons
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class PerformanceTestPluginIntegrationSpec extends Specification {

    private static final String SKIP_PROPERTY = 'libprunusSkipPerformanceTests'
    private static final String MEASURED = 'measured'
    private static final String OUTSIDE = 'outside'
    private static final List<String> ORDERED_PROJECTS = ['alpha', 'middle', 'zulu'].asImmutable()
    private static final List<String> INCLUDED_PREDECESSORS =
        [INCLUDED_ROOT_TEST, INCLUDED_PROJECT_CHECK, INCLUDED_PROJECT_TEST, INCLUDED_PITEST].asImmutable()
    private static final String SECOND_MEASUREMENT_SPEC = 'SecondMeasurementSpec'
    private static final String SECOND_ORDINARY_SPEC = 'SecondOrdinarySpec'
    private static final String REPOSITORY_TIMEOUT = Duration.ofMinutes(30).toString()

    @Shared
    @TempDir
    Path testKitDirectory

    @TempDir
    Path projectDirectory

    def cleanupSpec() {
        TestKitDaemons.stop(testKitDirectory)
    }

    def "root build reports each test class only in its own suite"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.measurementProject(MEASURED)

        when:
        def result = fixture.runner('build').build()

        then:
        verifyAll {
            result.task(":$MEASURED:test")?.outcome == SUCCESS
            result.task(":$MEASURED:performanceTest")?.outcome == SUCCESS
            reportedClasses(fixture.path("$MEASURED/build/test-results/test")) == ["fixture.$ORDINARY_SPEC".toString()]
            reportedClasses(fixture.path("$MEASURED/build/test-results/performanceTest")) == ["fixture.$MEASUREMENT_SPEC".toString()]
        }
    }

    def "parallel build finishes all ordinary tests and PIT before measurements run serially in project path order"() {
        given:
        def fixture = orderingBuild()
        fixture.ordinaryTestInRoot()
        fixture.ordinaryProjectWithFunctionalTest(OUTSIDE)
        fixture.pitest(OUTSIDE)
        def predecessors = orderedProjectTasks('test') + [':test', ":$OUTSIDE:test", ":$OUTSIDE:functionalTest",
            ":$OUTSIDE:pitest"] + INCLUDED_PREDECESSORS
        def measurements = orderedProjectTasks('performanceTest')

        when:
        def result = fixture.runner('build', '--parallel').build()
        def times = fixture.taskTimes()

        then:
        verifyAll {
            verifySuccessfulTasks(result, predecessors + measurements)
            reportedClasses(fixture.path('build/test-results/test')) == ["fixture.$ROOT_SPEC".toString()]
            Files.readAllLines(fixture.path('missing-root-test-predecessors.txt')).isEmpty()
            verifyEach(measurements) { measurement ->
                predecessors.each { predecessor -> finishesBefore(times, predecessor, measurement) }
            }
            finishesBefore(times, measurements[0], measurements[1])
            finishesBefore(times, measurements[1], measurements[2])
        }
    }

    def "reverse requested nonadjacent measurements run serially after the included build test and PIT"() {
        given:
        def fixture = orderingBuild()
        def (first, middle, last) = orderedProjectTasks('performanceTest')

        when:
        def result = fixture.runner(last, first, '--parallel').build()
        def times = fixture.taskTimes()

        then:
        verifyAll {
            verifySuccessfulTasks(result, INCLUDED_PREDECESSORS + [first, last])
            result.task(middle) == null
            verifyEach(orderedProjectTasks('test')) { task ->
                result.task(task) == null
            }
            verifyEach(INCLUDED_PREDECESSORS) { predecessor ->
                finishesBefore(times, predecessor, first)
            }
            finishesBefore(times, first, last)
        }
    }

    def "direct measurement follows the included root test and child check without selecting root verification"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.includedTestAndPitest()
        fixture.measurementProject(MEASURED)
        fixture.recordTaskEvents()
        def measurementTask = ":$MEASURED:performanceTest".toString()

        when:
        def result = fixture.runner(measurementTask).build()
        def times = fixture.taskTimes()

        then:
        verifyAll {
            verifySuccessfulTasks(result, INCLUDED_PREDECESSORS + [measurementTask])
            result.task(':check') == null
            result.task(':rootVerification') == null
            result.task(":$MEASURED:test") == null
            verifyEach(INCLUDED_PREDECESSORS) { predecessor ->
                finishesBefore(times, predecessor, measurementTask)
            }
            Files.readAllLines(fixture.witnessPath(MEASURED, MEASUREMENT_SPEC)).size() == 1
        }
    }

    def "a passing included child test cannot replace a failing included root test even with continued execution"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.includedTestAndPitest()
        fixture.failIncludedRootTest()
        fixture.measurementProject(MEASURED)
        def measurementTask = ":$MEASURED:performanceTest"

        when:
        def result = fixture.runner(measurementTask, '--continue').buildAndFail()

        then:
        verifyAll {
            result.task(INCLUDED_ROOT_TEST)?.outcome == FAILED
            result.output.contains('Included root test failed')
            verifySuccessfulTasks(result, [INCLUDED_PROJECT_CHECK, INCLUDED_PROJECT_TEST, INCLUDED_PITEST])
            result.task(':check') == null
            result.task(':rootVerification') == null
            result.task(measurementTask) == null
            Files.notExists(fixture.witnessPath(MEASURED, MEASUREMENT_SPEC))
        }
    }

    def "direct measurement succeeds with an empty root check and no included work"() {
        given:
        def fixture = new PerformanceTestBuild(projectDirectory, testKitDirectory)
        fixture.emptyRootCheck()
        fixture.measurementProject(MEASURED)

        when:
        def result = fixture.runner(":$MEASURED:performanceTest").build()

        then:
        verifyDirectMeasurementWithoutPrerequisites(result, fixture)
    }

    def "direct measurement succeeds without a root check or included work"() {
        given:
        def fixture = new PerformanceTestBuild(projectDirectory, testKitDirectory)
        fixture.measurementProject(MEASURED)

        when:
        def result = fixture.runner(":$MEASURED:performanceTest").build()

        then:
        verifyDirectMeasurementWithoutPrerequisites(result, fixture)
    }

    def "two ordinary classes use separate workers and two measurement classes use #measurementWorkers"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.measurementProject(MEASURED)
        fixture.witness(MEASURED, 'test', SECOND_ORDINARY_SPEC)
        fixture.witness(MEASURED, 'performanceTest', SECOND_MEASUREMENT_SPEC)
        if (forceFreshWorkers) {
            fixture.forceFreshMeasurementWorkers(MEASURED)
        }

        when:
        def result = fixture.runner('build').build()
        def ordinary = workerIds(fixture, ORDINARY_SPEC, SECOND_ORDINARY_SPEC)
        def measurement = workerIds(fixture, MEASUREMENT_SPEC, SECOND_MEASUREMENT_SPEC)

        then:
        verifyAll {
            result.task(":$MEASURED:test")?.outcome == SUCCESS
            result.task(":$MEASURED:performanceTest")?.outcome == SUCCESS
            ordinary.size() == 2
            measurement.size() == expectedWorkers
            ordinary.intersect(measurement).isEmpty()
        }

        where:
        forceFreshWorkers || expectedWorkers | measurementWorkers
        false             || 1               | 'one shared worker'
        true              || 2               | 'separate workers when forced to refork'
    }

    def "measurement keeps one worker when its task is configured before build logic is applied"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.reversePluginOrderProject(MEASURED)
        fixture.witness(MEASURED, 'test', SECOND_ORDINARY_SPEC)
        fixture.witness(MEASURED, 'performanceTest', SECOND_MEASUREMENT_SPEC)

        when:
        def result = fixture.runner(":$MEASURED:test", ":$MEASURED:performanceTest",
            '-Pprunus.test.maxParallelForks=2').build()
        def ordinary = workerIds(fixture, ORDINARY_SPEC, SECOND_ORDINARY_SPEC)
        def measurement = workerIds(fixture, MEASUREMENT_SPEC, SECOND_MEASUREMENT_SPEC)

        then:
        verifyAll {
            result.task(":$MEASURED:test")?.outcome == SUCCESS
            result.task(":$MEASURED:performanceTest")?.outcome == SUCCESS
            ordinary.size() == 2
            measurement.size() == 1
            ordinary.intersect(measurement).isEmpty()
        }
    }

    def "a project with the build logic plans its PIT before its measurement in one build without a task cycle"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.buildLogicMeasurementProject(MEASURED)
        def pitest = ":$MEASURED:pitest".toString()
        def measurement = ":$MEASURED:performanceTest".toString()

        when:
        def result = fixture.runner('build', '--dry-run').build()
        def planned = result.output.readLines().findAll { it.endsWith(' SKIPPED') }.collect { it - ' SKIPPED' }

        then:
        verifyAll {
            planned.contains(pitest)
            planned.contains(measurement)
            planned.indexOf(pitest) < planned.indexOf(measurement)
        }
    }

    def "true skips measurement after a passing build and runs the ordinary test again"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.measurementProject(MEASURED)
        def measurementWitness = fixture.witnessPath(MEASURED, MEASUREMENT_SPEC)
        def ordinaryWitness = fixture.witnessPath(MEASURED, ORDINARY_SPEC)
        def verification = fixture.runner('build', "-P$SKIP_PROPERTY=false").build()
        assert verification.task(":$MEASURED:performanceTest")?.outcome == SUCCESS
        assert verification.task(":$MEASURED:test")?.outcome == SUCCESS
        assert Files.readAllLines(measurementWitness).size() == 1
        assert Files.readAllLines(ordinaryWitness).size() == 1

        when:
        def result = fixture.runner('build', '--rerun-tasks', "-P$SKIP_PROPERTY=true").build()

        then:
        verifyAll {
            result.task(":$MEASURED:performanceTest")?.outcome == SKIPPED
            result.task(":$MEASURED:test")?.outcome == SUCCESS
            Files.readAllLines(measurementWitness).size() == 1
            Files.readAllLines(ordinaryWitness).size() == 2
        }
    }

    def "an invalid measurement opt out fails the build and names the property"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.measurementProject(MEASURED)
        def task = ":$MEASURED:performanceTest"
        def witness = fixture.witnessPath(MEASURED, MEASUREMENT_SPEC)
        def control = fixture.runner(task, "-P$SKIP_PROPERTY=false").build()
        def previousExecutions = Files.readAllLines(witness)
        assert control.task(task)?.outcome == SUCCESS
        assert previousExecutions.size() == 1
        def invalidValue = 'yes'

        when:
        def result = fixture.runner(task, "-P$SKIP_PROPERTY=$invalidValue").buildAndFail()

        then:
        verifyAll {
            result.output.contains("$SKIP_PROPERTY must be 'true' or 'false', got '$invalidValue'")
            Files.readAllLines(witness) == previousExecutions
        }
    }

    def "PIT runs ordinary tests and its effective classpath #measurementInput"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.measurementProject(MEASURED)
        fixture.pitest(MEASURED, includeMeasurementOutput)
        def ordinaryClass = "fixture/${ORDINARY_SPEC}.class".toString()
        def measurementClass = "fixture/${MEASUREMENT_SPEC}.class".toString()

        when:
        def result = fixture.runner(":$MEASURED:performanceTestClasses", ":$MEASURED:pitest").build()
        def input = pitestInput(fixture, [ordinaryClass, measurementClass, MEASUREMENT_RESOURCE])

        then:
        verifyAll {
            result.task(":$MEASURED:pitest")?.outcome == SUCCESS
            Files.isRegularFile(fixture.path("$MEASURED/build/classes/groovy/performanceTest/$measurementClass"))
            Files.isRegularFile(fixture.path("$MEASURED/build/resources/performanceTest/$MEASUREMENT_RESOURCE"))
            Files.readAllLines(fixture.witnessPath(MEASURED, ORDINARY_SPEC)).contains('pitest')
            input.contains(ordinaryClass)
            input.contains(measurementClass) == includeMeasurementOutput
            input.contains(MEASUREMENT_RESOURCE) == includeMeasurementOutput
        }

        where:
        includeMeasurementOutput || measurementInput
        false                    || 'excludes measurement output by default'
        true                     || 'reveals both witnesses when measurement output is added'
    }

    def "measurement and ordinary tests carry the repository deadline and measurement keeps one fork without forking per class"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.stalledMeasurementProject(MEASURED)

        when:
        def result = fixture.runner('help').build()

        then:
        verifyAll {
            configuredValue(result, "timeout :$MEASURED:performanceTest") == REPOSITORY_TIMEOUT
            configuredValue(result, "timeout :$MEASURED:test") == REPOSITORY_TIMEOUT
            configuredValue(result, "forks :$MEASURED:performanceTest") == '1/0'
        }
    }

    def "a stalled measurement task fails at its task deadline naming its task and leaves no worker running"() {
        given:
        def fixture = buildWithIncludedCheck()
        fixture.stalledMeasurementProject(MEASURED)
        def task = ":$MEASURED:performanceTest"
        def runner = fixture.runner(task, "-P$SHORT_TIMEOUT_PROPERTY=${SHORT_TIMEOUT.toSeconds()}")

        when:
        def timeout = TaskTimeoutForks.run(runner, testKitDirectory, fixture.stallReadyFile(MEASURED), task, [STALL_WORKER])
        def result = timeout.result()

        then:
        verifyAll {
            result.task(task)?.outcome == FAILED
            reportsTimeout(result.output, task)
            timeout.liveForks().isEmpty()
        }
    }

    private PerformanceTestBuild buildWithIncludedCheck() {
        def fixture = new PerformanceTestBuild(projectDirectory, testKitDirectory)
        fixture.includedCheck()
        fixture
    }

    private PerformanceTestBuild orderingBuild() {
        def fixture = buildWithIncludedCheck()
        fixture.includedTestAndPitest()
        ORDERED_PROJECTS.each { fixture.measurementProject(it) }
        fixture.recordTaskEvents()
        fixture
    }

    private static boolean reportsTimeout(String output, String task) {
        output.readLines().collate(2, 1, false).any { lines ->
            lines[0].trim().startsWith("Execution failed for task '$task'") &&
                lines[1].trim() == '> Timeout has been exceeded'
        }
    }

    private static List<String> orderedProjectTasks(String taskName) {
        ORDERED_PROJECTS.collect { ":$it:$taskName".toString() }
    }

    private void verifySuccessfulTasks(BuildResult result, List<String> expected) {
        def paths = expected.collect { it.toString() }
        def observed = result.tasks.findAll { it.path in paths }
        assert !paths.isEmpty()
        assert observed.size() == paths.size()
        assert observed*.path.toSet() == paths.toSet()
        verifyEach(observed) { task ->
            task.outcome == SUCCESS
        }
    }

    private void verifyDirectMeasurementWithoutPrerequisites(BuildResult result, PerformanceTestBuild fixture) {
        verifyAll {
            result.task(":$MEASURED:performanceTest")?.outcome == SUCCESS
            Files.readAllLines(fixture.witnessPath(MEASURED, MEASUREMENT_SPEC)).size() == 1
            result.task(":$MEASURED:test") == null
            result.task(':check') == null
            verifyEach(INCLUDED_PREDECESSORS) { task ->
                result.task(task) == null
            }
        }
    }

    private static void finishesBefore(Map<String, List<Long>> times, String predecessor, String successor) {
        def earlier = times[predecessor]
        def later = times[successor]
        assert earlier != null: "Missing task event for $predecessor"
        assert later != null: "Missing task event for $successor"
        assert earlier.last() <= later.first(): "$predecessor ran at $earlier and $successor ran at $later"
    }

    private static Set<String> workerIds(PerformanceTestBuild fixture, String... classes) {
        classes.collect { name ->
            def workers = Files.readAllLines(fixture.witnessPath(MEASURED, name))
            assert workers.size() == 1
            assert workers.first() ==~ /\d+/
            workers.first()
        }.toSet()
    }

    private static List<String> reportedClasses(Path directory) {
        def parser = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
        Files.newDirectoryStream(directory, 'TEST-*.xml').withCloseable { reports ->
            reports.collectMany { report ->
                def cases = parser.parse(report.toFile()).getElementsByTagName('testcase')
                (0..<cases.length).collect { cases.item(it).getAttribute('classname') }
            }.sort()
        }
    }

    private static Set<String> pitestInput(PerformanceTestBuild fixture, List<String> witnesses) {
        def urls = Files.readAllLines(fixture.path("$MEASURED/build/pitClasspath")).collect { Path.of(it).toUri().toURL() }
        new URLClassLoader(urls as URL[], null).withCloseable { loader ->
            witnesses.findAll { loader.findResource(it) != null }.toSet()
        }
    }
}
