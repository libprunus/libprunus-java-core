package org.libprunus.buildguard.wiring

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.libprunus.buildguard.archive.ArchiveFormatViews
import org.libprunus.buildguard.report.PublicationSettlement
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.ArchiveSurface
import org.libprunus.buildguard.source.DevelopmentObjects
import org.libprunus.buildguard.source.ResolvedComponent
import org.libprunus.buildguard.source.ResolvedReferences
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.wiring.fixture.GradleProjectFixtures
import org.libprunus.buildguard.wiring.fixture.PublicationConsumer
import org.libprunus.buildguard.wiring.fixture.PublicationProvider
import spock.lang.Specification
import spock.lang.TempDir

class CheckPublicationContentsIntegrationSpec extends Specification {
    private static final String ARCHIVE = 'build/libs/ledger.jar'
    private static final String POM = 'build/publications/ledger/pom-default.xml'
    private static final String METADATA = 'build/publications/ledger/module.json'
    private static final String RESOURCES = 'build/resources/main'
    private static final String PROCESSED = 'build/publication/processResources.json'
    private static final String COPIED = 'build/publication/jar.json'
    private static final String SEED = 'seed/bindings.properties'
    private static final String COORDINATE = 'sample:provider:1'
    private static final String SERVICE = 'META-INF/services/java.lang.Runnable'
    private static final String IMPORTS = 'META-INF/spring/sample.AutoConfiguration.imports'
    private static final String MAIN = 'src/main/resources'
    private static final String TEST = 'src/test/resources'
    private static final String CLASSES = 'build/classes/java/main'

    @TempDir Path directory
    private Map gradle
    private def project
    private CheckPublicationContents check

    def cleanup() {
        if (project != null) gradle.stop(project)
    }

    def 'the publication receipt binds the production archive and descriptors to the exact runtime and clean rules'() {
        given:
        prepare([PublicationSettlement.DATA_RULE, PublicationSettlement.FIXTURE_RULE])
        write(SEED, 'seed.binding=enabled')
        write("$MAIN/bindings.properties", 'production.binding=enabled')
        write("$TEST/bindings.properties", 'fixture.binding=enabled')
        write('src/main/java/sample/Binding.java', 'package sample; class Binding { static class Detail {} }')
        check.javaSources.from(directory.resolve('src/main/java/sample/Binding.java').toFile())
        def provider = selectedProvider(SourceSetRole.MAIN)
        check.definitionArchives.from(provider.file.files)
        def consumer = classBytes(PublicationConsumer)
        def name = classEntry(PublicationConsumer)
        Files.write(preparePath("$CLASSES/$name"), consumer)
        stageArchive([
            (name): consumer,
            (SERVICE): "# provider\n${PublicationProvider.name}\n".toString(),
            (IMPORTS): PublicationProvider.name,
            'binding.txt': 'production.binding sample.Binding$Detail'
        ], [(name): "$CLASSES/$name".toString()])
        write(METADATA, '{"component":{"group":"sample","module":"ledger"}}')

        when:
        check.verify()

        then:
        def receipt = GuardReportJson.read(receiptPath(), PublicationSettlement)
        verifyAll {
            receipt.module() == project.path
            receipt.materials() == [ARCHIVE, POM, METADATA].collectEntries { [(it): digest(directory.resolve(it))] }
            receipt.runtimeComponents() == [COORDINATE] as Set
            receipt.ruleResults().collect { it.ruleId() }.toSet() == PublicationSettlement.RULES
            receipt.ruleResults().every { it.findings().isEmpty() }
        }
    }

    def 'a final resource referring to a seed-only object invalidates the previous publication receipt'() {
        given:
        prepare([PublicationSettlement.DATA_RULE])
        write(SEED, 'seed.binding=enabled')
        stageArchive(['binding.txt': 'seed.binding'])
        Files.writeString(receiptPath(), 'previous')

        when:
        check.verify()

        then:
        def refusal = thrown(IllegalStateException)
        verifyAll {
            refusal.message == 'Publication guard findings in :'
            Files.notExists(receiptPath())
        }
    }

    def 'a #site reference to a selected fixture prevents publication'() {
        given:
        prepare([PublicationSettlement.FIXTURE_RULE])
        selectedProvider(SourceSetRole.TEST_FIXTURES)
        def name = classEntry(PublicationConsumer)
        switch (site) {
            case ReferenceSite.MEMBER -> {
                def consumer = classBytes(PublicationConsumer)
                Files.write(preparePath("$CLASSES/$name"), consumer)
                stageArchive([(name): consumer], [(name): "$CLASSES/$name".toString()])
            }
            case ReferenceSite.SERVICE -> stageArchive([(SERVICE): "# provider\n${PublicationProvider.name}\n".toString()])
            case ReferenceSite.IMPORT -> stageArchive([(IMPORTS): PublicationProvider.name])
        }
        Files.writeString(receiptPath(), 'previous')

        when:
        check.verify()

        then:
        def refusal = thrown(IllegalStateException)
        verifyAll {
            refusal.message == 'Publication guard findings in :'
            Files.notExists(receiptPath())
        }

        where:
        site << ReferenceSite.values()
    }

    private enum ReferenceSite { MEMBER, SERVICE, IMPORT }

    private void prepare(List<String> rules) {
        gradle = GradleProjectFixtures.load()
        project = gradle.project(directory.toFile(), 'ledger')
        check = project.tasks.create(CheckPublicationContents.TASK, CheckPublicationContents)
        check.root.set(directory.toFile())
        check.module.set(project.path)
        check.buildPath.set(':')
        check.rules.set(rules)
        check.archives.set(ArchiveFormatViews.owner(project))
        check.receipt.set(receiptPath().toFile())
        check.roots.set([(MAIN): 'PRODUCTION', (TEST): 'TEST', 'src/main/java': 'PRODUCTION', (CLASSES): 'PRODUCTION'])
        check.resourceRoots.set([(MAIN): 'PRODUCTION', (TEST): 'TEST', 'src/testFixtures/resources': 'FIXTURE'])
        check.processedResources.set(RESOURCES)
        check.resourceReceipt.set(directory.resolve(PROCESSED).toFile())
        check.resourceTask.set(':processResources')
        check.compiledClasses.from(directory.resolve(CLASSES).toFile())
        check.copies.put(ARCHIVE, COPIED)
        check.owners.put(ARCHIVE, ':jar')
        check.poms.put('ledger', POM)
        check.metadata.put('ledger', METADATA)
        check.runtimeComponents.add(COORDINATE)
        write(POM, '<project><artifactId>ledger</artifactId></project>')

        def keys = [ArchiveSurface.FACT]
        if (PublicationSettlement.DATA_RULE in rules) keys.add(DevelopmentObjects.FACT)
        if (PublicationSettlement.FIXTURE_RULE in rules) keys.add(ResolvedReferences.CLASSES)
        def partition = { key -> [input: key.input().name(), sourceSet: 'MAIN', origin: 'PRODUCTION', task: check.name] }
        GuardReportJson.write(directory.resolve('config/build-guards/module.json'), [schemaVersion: 1,
            module: project.path, moduleRole: 'JAVA_LIBRARY', enabledRules: rules,
            partitions: keys.collect(partition), taskRoles: [(check.name): 'GUARD_INPUT', jar: 'PACKAGE'],
            factBindings: keys.collectEntries { key ->
                [(key.producerId()): [partition(key) + [task: check.name, schemaId: key.schemaId()]]]
            }, tableBindings: [RULE_DATA: [kind: 'RULE_DATA', schemaVersion: 1, inline: [seedSources: [SEED]]]]])
    }

    private PublicationClassReferences.Artifact selectedProvider(SourceSetRole sourceSet) {
        def file = preparePath('build/dependencies/provider.jar')
        archive(file, [(classEntry(PublicationProvider)): classBytes(PublicationProvider),
                       'META-INF/gradle-plugins/sample.binding.properties': 'implementation-class=sample.Provider'])
        def artifact = project.objects.newInstance(PublicationClassReferences.Artifact)
        artifact.file.from(file.toFile())
        artifact.variant.set(new ResolvedReferences.Variant(new ResolvedComponent.Module('sample', 'provider', '1'),
            'selected', sourceSet))
        check.compileSelection.add(artifact)
        check.runtimeSelection.add(artifact)
        artifact
    }

    private void stageArchive(Map<String, ?> entries, Map<String, String> classSources = [:]) {
        def resourceSources = (entries.keySet() - classSources.keySet()).collectEntries { name ->
            def source = "$MAIN/$name".toString()
            write(source, entries[name] as String)
            [(name): source]
        }
        def copySources = classSources + resourceSources.collectEntries { name, source -> [(name): "$RESOURCES/$name".toString()] }
        archive(preparePath(ARCHIVE), entries)
        GuardReportJson.write(directory.resolve(PROCESSED), new PublicationCopySources.Receipt(':processResources', resourceSources))
        GuardReportJson.write(directory.resolve(COPIED), new PublicationCopySources.Receipt(':jar', copySources))
    }

    private static void archive(Path file, Map<String, ?> entries) {
        new ZipOutputStream(Files.newOutputStream(file)).withCloseable { output ->
            entries.each { name, data ->
                output.putNextEntry(new ZipEntry(name))
                output.write(data instanceof byte[] ? data : data.getBytes('UTF-8'))
                output.closeEntry()
            }
        }
    }

    private static String classEntry(Class<?> type) { type.name.replace('.', '/') + '.class' }

    private static byte[] classBytes(Class<?> type) {
        type.getResourceAsStream(type.simpleName + '.class').withCloseable { it.readAllBytes() }
    }

    private static String digest(Path file) {
        HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(Files.readAllBytes(file)))
    }

    private Path receiptPath() { preparePath('build/' + CheckPublicationContents.RECEIPT) }

    private Path preparePath(String name) {
        def path = directory.resolve(name)
        Files.createDirectories(path.parent)
        path
    }

    private void write(String name, String contents) { Files.writeString(preparePath(name), contents) }
}
