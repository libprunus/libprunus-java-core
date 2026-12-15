package org.libprunus.buildlogic

import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.plugins.JavaTestFixturesPlugin
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.testfixtures.ProjectBuilder
import spock.lang.Specification
import spock.lang.TempDir

class MavenJavaPublishPluginSpec extends Specification {

    private static final String TEST_FIXTURES_CLASSIFIER = 'test-fixtures'

    @TempDir
    File projectDirectory

    def "the Maven publication carries the main jar and leaves the test fixtures out"() {
        given:
        def project = ProjectBuilder.builder().withProjectDir(projectDirectory).build()

        when:
        project.pluginManager.apply(JavaPlugin)
        project.pluginManager.apply(JavaTestFixturesPlugin)
        project.pluginManager.apply(MavenJavaPublishPlugin)
        def publication = project.extensions.getByType(PublishingExtension).publications
                .getByName(MavenJavaPublishPlugin.PUBLICATION_NAME) as MavenPublication
        def artifacts = publication.artifacts.collect { [it.extension, it.classifier] }

        then:
        verifyAll {
            artifacts.contains(['jar', null])
            artifacts.every { it[1] != TEST_FIXTURES_CLASSIFIER }
        }
    }

    def "the Maven publication carries the test fixtures jar when the switch is set after the plugin is applied"() {
        given:
        def project = ProjectBuilder.builder().withProjectDir(projectDirectory).build()
        project.pluginManager.apply(JavaPlugin)
        project.pluginManager.apply(JavaTestFixturesPlugin)
        project.pluginManager.apply(MavenJavaPublishPlugin)

        when:
        project.extensions.getByType(PublishedTestFixturesExtension).enabled.set(true)
        def publication = project.extensions.getByType(PublishingExtension).publications
                .getByName(MavenJavaPublishPlugin.PUBLICATION_NAME) as MavenPublication
        def artifacts = publication.artifacts.collect { [it.extension, it.classifier] }

        then:
        verifyAll {
            artifacts.contains(['jar', null])
            artifacts.contains(['jar', TEST_FIXTURES_CLASSIFIER])
        }
    }
}
