package org.libprunus.buildlogic

import info.solidsoft.gradle.pitest.PitestTask
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.testing.Test
import org.gradle.testfixtures.ProjectBuilder
import spock.lang.Specification
import spock.lang.TempDir

class JavaBuildLogicSpec extends Specification {

    private static final String TEST_KIT_ARGUMENT_PREFIX = '-Dorg.gradle.testkit.dir='
    private static final String STUB_VERSION = '0.0.0-stub'

    @TempDir
    File projectDirectory

    def "Test workers and PIT minions share a persistent TestKit directory"() {
        given:
        def project = ProjectBuilder.builder().withProjectDir(projectDirectory).build()
        project.pluginManager.apply(JavaPlugin)
        def versions = Stub(VersionCatalog) {
            findVersion('pitest-core') >> Optional.of(project.dependencies.create("org.pitest:pitest:${STUB_VERSION}").versionConstraint)
            findVersion('pitest-junit5') >> Optional.of(project.dependencies.create("org.pitest:pitest-junit5-plugin:${STUB_VERSION}").versionConstraint)
        }
        def buildLogic = new JavaBuildLogic(project, versions)
        def expectedArgument = TEST_KIT_ARGUMENT_PREFIX + new File(project.gradle.gradleUserHomeDir, 'test-kit').absolutePath

        when:
        buildLogic.configureTestTasks()
        buildLogic.configurePitest()
        def test = project.tasks.named('test', Test).get()
        def pitest = project.tasks.named('pitest', PitestTask).get()

        then:
        verifyAll {
            test.allJvmArgs.findAll { it.startsWith(TEST_KIT_ARGUMENT_PREFIX) } == [expectedArgument]
            pitest.childProcessJvmArgs.get().findAll { it.startsWith(TEST_KIT_ARGUMENT_PREFIX) } == [expectedArgument]
        }
    }
}
