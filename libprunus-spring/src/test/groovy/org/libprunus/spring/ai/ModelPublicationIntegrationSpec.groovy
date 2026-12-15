package org.libprunus.spring.ai

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

@Timeout(value = 2, unit = TimeUnit.MINUTES)
class ModelPublicationIntegrationSpec extends Specification {
    private enum Scenario { SEND, WITHOUT_TRANSPORT, DUPLICATE_PROTOCOL }

    @TempDir Path directory

    def 'a standalone Spring consumer exercises #scenario through the published Maven artifacts'() {
        given:
        def fixture = Path.of('src/test/consumer')
        Files.walk(fixture).withCloseable { paths ->
            paths.forEach { path ->
                def target = directory.resolve(fixture.relativize(path))
                if (Files.isDirectory(path)) Files.createDirectories(target)
                else Files.copy(path, target)
            }
        }
        def arguments = ['run', "--args=${scenario.name()}", '--console=plain']
        ['candidateRepository', 'candidateVersion', 'bootVersion'].each { name ->
            arguments.add("-P${name}=${System.getProperty(name)}")
        }
        if (scenario == Scenario.WITHOUT_TRANSPORT) arguments.add('-PwithoutTransport')

        when:
        def result = GradleRunner.create().withProjectDir(directory.toFile()).withDebug(true)
            .withArguments(arguments.collect { it.toString() }).build()

        then:
        result.task(':run').outcome == TaskOutcome.SUCCESS

        where:
        scenario << Scenario.values()
    }
}
