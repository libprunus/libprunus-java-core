package org.libprunus.core.plugin.buildlogic

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.core.plugin.aot.fixture.IntegrationTestRepo
import spock.lang.Specification
import spock.lang.TempDir

class JavaBuildLogicErrorProneIntegrationSpec extends Specification {

    @TempDir
    File projectDirectory

    def "compileJava emits the consumer class when the switch statement handles both enum constants"() {
        given:
        def runner = enumSwitchProject('case RIGHT -> offset = 1;')

        when:
        def result = runner.build()

        then:
        verifyAll {
            result.task(':compileJava').outcome == TaskOutcome.SUCCESS
            new File(projectDirectory, 'build/classes/java/main/sample/Direction.class').isFile()
            !result.output.contains('[ExplicitEnumLabels]')
            !result.output.contains('[MissingCasesInEnumSwitch]')
        }
    }

    def "compileJava reports ExplicitEnumLabels and emits no consumer class when the switch statement omits RIGHT"() {
        given:
        def runner = enumSwitchProject('')

        when:
        def result = runner.buildAndFail()

        then:
        verifyAll {
            result.task(':compileJava').outcome == TaskOutcome.FAILED
            result.output.readLines().any {
                it.contains('Direction.java:') && it.contains('error:') && it.contains('[ExplicitEnumLabels]')
            }
            !result.output.contains('[MissingCasesInEnumSwitch]')
            !new File(projectDirectory, 'build/classes/java/main/sample/Direction.class').exists()
        }
    }

    private GradleRunner enumSwitchProject(String rightCase) {
        new File(projectDirectory, 'settings.gradle').text = "rootProject.name = 'enum-switch'\n"
        new File(projectDirectory, 'build.gradle').text = """
            plugins { id 'org.libprunus.libprunus-core-plugin' }
            repositories {
                ${IntegrationTestRepo.repositoryBlock(0)}
                mavenCentral()
            }
        """
        def sourceDirectory = new File(projectDirectory, 'src/main/java/sample')
        sourceDirectory.mkdirs()
        new File(sourceDirectory, 'Direction.java').text = """
            package sample;

            @org.jspecify.annotations.NullMarked
            enum Direction {
                LEFT, RIGHT;

                int offset() {
                    int offset = 0;
                    switch (this) {
                        case LEFT -> offset = -1;
                        ${rightCase}
                    }
                    return offset;
                }
            }
        """.stripIndent()
        GradleRunner.create()
                .withProjectDir(projectDirectory)
                .withPluginClasspath()
                .withDebug(true)
                .withArguments('compileJava', '--no-build-cache')
    }
}
