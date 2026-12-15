package org.libprunus.buildguard.wiring

import java.nio.file.Path
import org.gradle.api.internal.tasks.TaskExecutionOutcome
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.libprunus.buildguard.report.PublicationSettlement
import org.libprunus.buildguard.wiring.fixture.GradleProjectFixtures
import spock.lang.Specification
import spock.lang.TempDir

class PublicationInputsIntegrationSpec extends Specification {
    @TempDir Path directory
    private Map gradle
    private def project

    def cleanup() {
        if (project != null) gradle.stop(project)
    }

    def 'publication admission binds actual Maven producers and their source origins to both rule settlement and upload'() {
        given:
        gradle = GradleProjectFixtures.load()
        project = gradle.project(directory.toFile(), 'ledger')
        project.group = 'sample'
        project.version = '1'
        project.pluginManager.apply('java-test-fixtures')
        project.pluginManager.apply('maven-publish')
        def publishing = project.extensions.getByType(PublishingExtension)
        publishing.publications.create('ledger', MavenPublication) { from(project.components.java) }
        def settlement = project.tasks.register('settle', ModuleGuardHost)
        // The assertions inspect output locations from the producer providers without running a publication.
        ['generatePomFileForLedgerPublication', 'generateMetadataFileForLedgerPublication'].each { name ->
            project.tasks.getByName(name).state.setOutcome(TaskExecutionOutcome.UP_TO_DATE)
        }

        when:
        PublicationInputs.install(project, [PublicationSettlement.DATA_RULE, PublicationSettlement.FIXTURE_RULE], settlement)

        then:
        def task = project.tasks.named(CheckPublicationContents.TASK, CheckPublicationContents).get()
        def archive = project.tasks.getByName('jar').archiveFile.get().asFile.toPath()
        def archivePath = directory.relativize(archive).toString()
        def upload = project.tasks.getByName('publishLedgerPublicationToMavenLocal')
        def testFixturesArchive = project.tasks.getByName('testFixturesJar').archiveFile.get().asFile.toPath()
        def fixturesPath = directory.relativize(testFixturesArchive).toString()
        verifyAll {
            task.rules.get().toSet() == PublicationSettlement.RULES
            task.resourceRoots.get() == ['src/main/resources': 'PRODUCTION', 'src/test/resources': 'TEST',
                'src/testFixtures/resources': 'FIXTURE']
            task.owners.get() == [(archivePath): ':jar', (fixturesPath): ':testFixturesJar']
            task.copies.get().keySet() == [archivePath, fixturesPath] as Set
            task.poms.get() == [ledger: 'build/publications/ledger/pom-default.xml']
            task.metadata.get() == [ledger: 'build/publications/ledger/module.json']
            task.resourceTask.get() == ':processResources'
            task.processedResources.get() == 'build/resources/main'
            upload.taskDependencies.getDependencies(upload).contains(task)
            settlement.get().publicationReceipt.get().asFile.toPath() == directory.resolve('build/' + CheckPublicationContents.RECEIPT)
            task.compiledClasses.files*.toPath() == [directory.resolve('build/classes/java/main')]
        }
    }

    def 'projects without Maven publication have no publication admission task'() {
        given:
        gradle = GradleProjectFixtures.load()
        project = gradle.project(directory.toFile(), 'ledger')
        def settlement = project.tasks.register('settle', ModuleGuardHost)

        when:
        PublicationInputs.install(project, [PublicationSettlement.DATA_RULE], settlement)

        then:
        verifyAll {
            project.tasks.findByName(CheckPublicationContents.TASK) == null
            !settlement.get().publicationReceipt.isPresent()
        }
    }
}
