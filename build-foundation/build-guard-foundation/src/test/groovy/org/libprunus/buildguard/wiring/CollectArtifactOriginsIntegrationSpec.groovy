package org.libprunus.buildguard.wiring

import org.gradle.testfixtures.ProjectBuilder
import org.libprunus.buildguard.classfile.SelectedArtifactOrigins
import org.libprunus.buildguard.classfile.fixture.MemberSites
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.ResolvedComponent
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CollectArtifactOriginsIntegrationSpec extends Specification {
    @TempDir Path directory

    def 'the compiler configuration records the selected component artifact and variant without crediting a second available version'() {
        given:
        def project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build()
        project.pluginManager.apply('java')
        def archiveOwner = org.libprunus.buildguard.archive.ArchiveFormatViews.owner(project).get()
        def repository = directory.resolve('repository')
        def classEntry = MemberSites.name.replace('.', '/') + '.class'
        ['1.0', '2.0'].each { version ->
            def folder = Files.createDirectories(repository.resolve("example/parts/${version}"))
            Files.writeString(folder.resolve("parts-${version}.pom"), """<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>parts</artifactId><version>${version}</version></project>""")
            new ZipOutputStream(Files.newOutputStream(folder.resolve("parts-${version}.jar"))).withCloseable { archive ->
                archive.putNextEntry(new ZipEntry(classEntry))
                MemberSites.getResourceAsStream('/' + classEntry).withCloseable { it.transferTo(archive) }
                archive.closeEntry()
            }
        }
        project.repositories.maven { url = repository.toUri(); metadataSources { mavenPom() } }
        project.dependencies.add('implementation', 'example:parts:1.0')
        def key = SelectedArtifactOrigins.KEY
        def role = [input: 'CLASS_FILES', sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
        def snapshot = 'snapshotGuardClasses'
        def partition = 'MAIN/PRODUCTION/' + snapshot
        GuardReportJson.write(directory.resolve('config/build-guards/module.json'),
            [schemaVersion: 1, module: project.path, moduleRole: 'JAVA_LIBRARY', partitions: [role], enabledRules: ['production-static-state'],
             taskRoles: [(snapshot): 'GUARD_INPUT'], factBindings: [(key.producerId()): [role + [schemaId: key.schemaId(), task: snapshot]]]])
        ModuleGuardHost.install(project, { true })
        def capture = project.tasks.withType(CollectArtifactOrigins).getByName(snapshot + "MAINPRODUCTIONOrigins")

        when:
        capture.collect()

        then:
        def recorded = GuardReportJson.read(capture.receipt.get().asFile.toPath(), CollectArtifactOrigins.Receipt)
        def paths = recorded.origins().classpaths()
        def selected = paths.first().modules()
        verifyAll {
            recorded.task() == snapshot
            recorded.partition() == partition
            paths*.partition() == [partition]
            paths*.consumer() == [new ResolvedComponent.Project(':', project.path)]
            paths.first().projects().empty
            selected*.component() == [new ResolvedComponent.Module('example', 'parts', '1.0')]
            selected*.artifact() == ['parts-1.0.jar']
            selected.first().classEntries() == Set.of(classEntry)
            selected.first().variant().capabilities() == [new SelectedArtifactOrigins.Capability('example', 'parts', '1.0')]
            selected.first().variant().attributes()['org.gradle.usage'] == 'java-api'
        }

        cleanup:
        archiveOwner?.close()
    }
}
