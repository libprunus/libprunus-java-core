package org.libprunus.buildlogic

import static org.gradle.testkit.runner.TaskOutcome.FAILED
import static org.gradle.testkit.runner.TaskOutcome.SUCCESS
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.COUNTER_CLASS
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.CUSTOM_TEST
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.PITEST
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.PIT_MAIN
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.PIT_MINION
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.SPEC_CLASS
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.SUCCESS_MARKER
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.TEST_FEATURE
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.TEST_WORKER
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.configuredTimeout
import static org.libprunus.buildlogic.fixture.TaskTimeoutBuild.taskPath

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import org.libprunus.buildlogic.fixture.TaskTimeoutBuild
import org.libprunus.buildlogic.fixture.TaskTimeoutForks
import org.libprunus.buildlogic.fixture.TestKitDaemons
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class JavaBuildLogicTimeoutIntegrationSpec extends Specification {
    private static final String TEST_DEFAULT = Duration.ofMinutes(30).toString()
    private static final String PITEST_DEFAULT = Duration.ofMinutes(110).toString()

    @Shared
    @TempDir
    Path projectDirectory

    @Shared
    @TempDir
    Path testKitDirectory

    @Shared
    TaskTimeoutBuild fixture

    def setupSpec() {
        fixture = new TaskTimeoutBuild(projectDirectory, testKitDirectory)
    }

    def cleanupSpec() {
        TestKitDaemons.stop(testKitDirectory)
    }

    def 'ordinary Test tasks carry the deadline and the custom task writes its result and the measurement task carries the same deadline'() {
        given:
        def scenario = 'test-completes'

        when:
        def result = TaskTimeoutForks.run(fixture.runner(CUSTOM_TEST, scenario), testKitDirectory, taskPath(CUSTOM_TEST))
        def report = fixture.outputs(scenario).resolve("test-results/$CUSTOM_TEST/TEST-${SPEC_CLASS}.xml")

        then:
        verifyAll {
            result.task(taskPath(CUSTOM_TEST))?.outcome == SUCCESS
            xmlElements(report, 'testcase') == [[classname: SPEC_CLASS, name: TEST_FEATURE]]
            xmlElements(report, 'failure').isEmpty()
            Files.readString(fixture.successFile(scenario)) == SUCCESS_MARKER
            configuredTimeout(result, CUSTOM_TEST) == TEST_DEFAULT
            configuredTimeout(result, 'test') == TEST_DEFAULT
            configuredTimeout(result, 'performanceTest') == TEST_DEFAULT
        }
    }

    def 'ordinary Test times out after its feature starts and its worker exits'() {
        given:
        def scenario = 'test-hangs'
        def task = taskPath(CUSTOM_TEST)

        when:
        def timeout = TaskTimeoutForks.run(fixture.runner(CUSTOM_TEST, scenario, true), testKitDirectory,
            fixture.readyFile(scenario), task, [TEST_WORKER])
        def result = timeout.result()

        then:
        verifyAll {
            result.task(task)?.outcome == FAILED
            reportsTimeout(result.output, task)
            Files.notExists(fixture.successFile(scenario))
            configuredTimeout(result, CUSTOM_TEST) == TEST_DEFAULT
            timeout.liveForks().isEmpty()
        }
    }

    def 'repository PIT carries the deadline and reports the executed mutation'() {
        given:
        def scenario = 'pit-completes'

        when:
        def result = TaskTimeoutForks.run(fixture.runner(PITEST, scenario), testKitDirectory, taskPath(PITEST))
        def report = fixture.outputs(scenario).resolve('reports/pitest/mutations.xml')

        then:
        verifyAll {
            result.task(taskPath(PITEST))?.outcome == SUCCESS
            xmlElements(report, 'mutation') == [[status: 'KILLED', numberOfTestsRun: '1', mutatedClass: COUNTER_CLASS]]
            Files.readString(fixture.successFile(scenario)) == SUCCESS_MARKER
            configuredTimeout(result, PITEST) == PITEST_DEFAULT
        }
    }

    def 'repository PIT times out during mutation discovery and both JVMs exit'() {
        given:
        def scenario = 'pit-hangs'
        def task = taskPath(PITEST)

        when:
        def timeout = TaskTimeoutForks.run(fixture.runner(PITEST, scenario, true), testKitDirectory,
            fixture.readyFile(scenario), task, [PIT_MINION, PIT_MAIN])
        def result = timeout.result()

        then:
        verifyAll {
            result.task(task)?.outcome == FAILED
            reportsTimeout(result.output, task)
            Files.notExists(fixture.successFile(scenario))
            configuredTimeout(result, PITEST) == PITEST_DEFAULT
            timeout.liveForks().isEmpty()
        }
    }

    private static boolean reportsTimeout(String output, String task) {
        output.readLines().collate(2, 1, false).any { lines ->
            lines[0].trim().startsWith("Execution failed for task '$task'") &&
                lines[1].trim() == '> Timeout has been exceeded'
        }
    }

    private static List<Map<String, String>> xmlElements(Path report, String tag) {
        def document = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().parse(report.toFile())
        def elements = document.getElementsByTagName(tag)
        (0..<elements.length).collect { index ->
            def element = elements.item(index)
            switch (tag) {
                case 'testcase':
                    return [classname: element.getAttribute('classname'), name: element.getAttribute('name')]
                case 'mutation':
                    return [status: element.getAttribute('status'), numberOfTestsRun: element.getAttribute('numberOfTestsRun'),
                        mutatedClass: element.getElementsByTagName('mutatedClass').item(0).textContent]
                default:
                    return [:]
            }
        }
    }
}
