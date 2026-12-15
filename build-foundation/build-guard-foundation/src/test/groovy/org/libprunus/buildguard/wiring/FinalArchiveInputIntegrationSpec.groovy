package org.libprunus.buildguard.wiring

import org.gradle.api.tasks.bundling.Jar
import org.gradle.testfixtures.ProjectBuilder
import org.libprunus.buildguard.archive.ArchiveFormatViews
import org.libprunus.buildguard.archive.FinalArchiveContents
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.ArchiveSurface.Channel
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.PartitionFacts.Partition
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FinalArchiveInputIntegrationSpec extends Specification {
    @TempDir Path directory
    private static final String ARCHIVE = 'build/packages/distribution.jar'
    private static final String SERVICE = 'META-INF/services/example.Service'
    private static final String IMPORTS = 'META-INF/spring/example.Configuration.imports'
    private static final int ARCHIVE_LIMIT = 65536
    private static final int ENTRY_LIMIT = 32
    private static final int DESCRIPTOR_LIMIT = 1024
    private ArchiveFormatViews.Owner owner

    def cleanup() { owner?.close() }

    def 'the archive producer indexes final descriptor lines and distinguishes an ordinary resource with identical content'() {
        given:
        def setup = configure(DESCRIPTOR_LIMIT)

        when:
        def receipt = setup.adapter.read(directory, directory.resolve('build'), setup.manifest, setup.partition, owner, setup.names)
        def artifact = receipt.context().model().view(FinalArchiveContents).files()[ARCHIVE]

        then:
        verifyAll {
            receipt.targets() == Set.of(ARCHIVE)
            artifact.entries().keySet() == Set.of(SERVICE, IMPORTS, 'payload.txt')
            artifact.entries()[SERVICE].channel() == Channel.SERVICE
            artifact.entries()[IMPORTS].channel() == Channel.SPRING_IMPORTS
            artifact.entries()[SERVICE].providers() == [new FinalArchiveContents.Descriptor(3, 'example.Provider')]
            artifact.entries()[IMPORTS].providers() == [new FinalArchiveContents.Descriptor(2, 'example.Configuration')]
            artifact.entries()['payload.txt'] == new FinalArchiveContents.Entry(Channel.RESOURCE, [])
        }
    }

    def 'an oversized provider descriptor prevents the final archive from producing a receipt'() {
        given:
        def setup = configure(1)

        when:
        setup.adapter.read(directory, directory.resolve('build'), setup.manifest, setup.partition, owner, setup.names)

        then:
        def failure = thrown(UncheckedIOException)
        failure.cause.message.contains('oversized')
    }

    private Map configure(int descriptorLimit) {
        def project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build()
        def role = [input: 'ARCHIVE', sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'distribution']
        def task = 'distribution'
        def manifestData = [schemaVersion: 1, module: project.path, moduleRole: 'JAVA_LIBRARY',
            partitions: [role], enabledRules: ['production-fixture-references'], taskRoles: [(task): 'PACKAGE'],
            factBindings: [(FinalArchiveContents.KEY.producerId()): [role + [task: task, schemaId: FinalArchiveContents.KEY.schemaId()]]],
            tableBindings: [THRESHOLDS: [kind: 'THRESHOLDS', schemaVersion: 1,
                inline: [maximumArchiveBytes: ARCHIVE_LIMIT, maximumEntries: ENTRY_LIMIT, maximumDescriptorBytes: descriptorLimit]]]]
        GuardReportJson.write(directory.resolve('config/build-guards/module.json'), manifestData)
        def file = directory.resolve(ARCHIVE)
        Files.createDirectories(file.parent)
        new ZipOutputStream(Files.newOutputStream(file)).withCloseable { archive ->
            [(SERVICE): '# bindings\n\nexample.Provider  # selected\n',
             (IMPORTS): '\r\nexample.Configuration\r\n', 'payload.txt': 'example.Provider'].each { entry, content ->
                archive.putNextEntry(new ZipEntry(entry))
                archive.write(content.getBytes('UTF-8'))
                archive.closeEntry()
            }
        }
        project.tasks.register(task, Jar) {
            archiveFileName.set(file.fileName.toString())
            destinationDirectory.set(file.parent.toFile())
        }
        ModuleGuardHost.install(project, { true })
        def host = project.tasks.getByName('settleBuildGuardRules')
        def partition = new Partition(InputKind.ARCHIVE, 'MAIN/PRODUCTION/' + task)
        def outputs = host.archiveOutputs.get()[partition.partitionKey()].files.files
        def paths = outputs.collect { directory.relativize(it.toPath()).toString() }.toSet()
        def manifest = ModuleRuleBindings.Manifest.read(directory, project.path)
        def adapter = ServiceLoader.load(ModuleGuardHost.InputAdapter, getClass().classLoader).find { it.input() == InputKind.ARCHIVE }
        def inventory = adapter.inventory(directory, manifest, manifest.partitions().first(), [(partition): paths])
        owner = host.archiveOwner.get()
        [manifest: manifest, adapter: adapter, partition: partition, names: inventory[partition]]
    }
}
