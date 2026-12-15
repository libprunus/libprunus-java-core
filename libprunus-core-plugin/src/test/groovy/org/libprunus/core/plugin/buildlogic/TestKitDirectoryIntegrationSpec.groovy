package org.libprunus.core.plugin.buildlogic

import org.gradle.testkit.runner.GradleRunner
import spock.lang.Specification
import spock.lang.TempDir

class TestKitDirectoryIntegrationSpec extends Specification {

    private static final String TEST_KIT_DIRECTORY_PROPERTY = 'org.gradle.testkit.dir'
    private static final String REPORT_TASK = 'reportGradleUserHome'
    private static final String HOME_REPORT_PREFIX = 'Nested Gradle user home: '

    @TempDir
    File projectDirectory

    def "TestKit uses the directory supplied by the Test task as the nested Gradle user home"() {
        given:
        def configuredDirectory = System.getProperty(TEST_KIT_DIRECTORY_PROPERTY)
        assert configuredDirectory : "Expected ${TEST_KIT_DIRECTORY_PROPERTY} from the Test task"
        def expectedHome = new File(configuredDirectory).canonicalPath
        def workerTemporaryDirectory = System.getProperty('org.gradle.internal.worker.tmpdir', System.getProperty('java.io.tmpdir'))
        def temporaryDefault = new File(workerTemporaryDirectory, '.gradle-test-kit').canonicalPath
        new File(projectDirectory, 'settings.gradle').text = "rootProject.name = 'test-kit-directory-probe'\n"
        new File(projectDirectory, 'build.gradle').text = """
            tasks.register('${REPORT_TASK}') {
                def nestedHome = gradle.gradleUserHomeDir.canonicalPath
                doLast { println '${HOME_REPORT_PREFIX}' + nestedHome }
            }
        """.stripIndent()

        when:
        def result = GradleRunner.create()
                .withProjectDir(projectDirectory)
                .withDebug(true)
                .withArguments('--offline', '--console=plain', REPORT_TASK)
                .build()

        then:
        def reportedHomes = result.output.readLines()
                .findAll { it.startsWith(HOME_REPORT_PREFIX) }
                .collect { it.substring(HOME_REPORT_PREFIX.length()) }
        verifyAll {
            reportedHomes == [expectedHome]
            temporaryDefault !in reportedHomes
        }
    }
}
