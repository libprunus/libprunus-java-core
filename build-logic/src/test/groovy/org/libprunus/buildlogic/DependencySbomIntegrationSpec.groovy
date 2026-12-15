package org.libprunus.buildlogic

import static org.gradle.testkit.runner.TaskOutcome.FAILED
import static org.gradle.testkit.runner.TaskOutcome.SUCCESS
import static org.libprunus.buildlogic.fixture.DependencySbomBuild.MISSING_MODULE
import static org.libprunus.buildlogic.fixture.DependencySbomBuild.RESOLVABLE_MODULE
import static org.libprunus.buildlogic.fixture.DependencySbomBuild.taskPath

import groovy.json.JsonSlurper
import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.buildlogic.fixture.DependencySbomBuild
import org.libprunus.buildlogic.fixture.TestKitDaemons
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class DependencySbomIntegrationSpec extends Specification {

    @Shared
    @TempDir
    Path testKitDirectory

    @TempDir
    Path projectDirectory

    def cleanupSpec() {
        TestKitDaemons.stop(testKitDirectory)
    }

    def "a fully resolvable runtime classpath produces an SBOM listing its component"() {
        given:
        def fixture = new DependencySbomBuild(projectDirectory, testKitDirectory)

        when:
        def result = fixture.runner().build()
        def names = componentNames(fixture.sbom())

        then:
        verifyAll {
            result.task(taskPath())?.outcome == SUCCESS
            names.contains(RESOLVABLE_MODULE)
            !names.contains(MISSING_MODULE)
        }
    }

    def "an unresolved runtime component fails the task, names the component and leaves no SBOM from an earlier run"() {
        given:
        def fixture = new DependencySbomBuild(projectDirectory, testKitDirectory)
        assert fixture.runner().build().task(taskPath())?.outcome == SUCCESS
        assert Files.isRegularFile(fixture.sbom())
        fixture.requireMissingRuntimeComponent()

        when:
        def result = fixture.runner().buildAndFail()

        then:
        verifyAll {
            result.task(taskPath())?.outcome == FAILED
            result.output.contains(MISSING_MODULE)
            Files.notExists(fixture.sbom())
        }
    }

    private static List<String> componentNames(Path sbom) {
        def document = new JsonSlurper().parse(sbom.toFile())
        document.components*.name.sort()
    }
}
