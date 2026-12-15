package org.libprunus.buildguard.wiring

import org.libprunus.buildguard.classfile.BytecodeReferences
import org.libprunus.buildguard.classfile.fixture.MemberSites
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.ClassSurface
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.PartitionFacts.Partition
import org.libprunus.buildguard.source.SymbolKind
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class PreWeaveClassInputIntegrationSpec extends Specification {
    @TempDir Path directory
    private static final String MODULE = ':sample'
    private static final String PRODUCER = 'snapshotGuardClasses'
    private static final String PARTITION = 'MAIN/PRODUCTION/' + PRODUCER

    def 'class inventory enumerates the raw compiler output and the adapter indexes a separate snapshot'() {
        given:
        def scope = [input: InputKind.CLASS_FILES, sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
        GuardReportJson.write(directory.resolve('config/build-guards/module.json'),
            [schemaVersion: 1, module: MODULE, moduleRole: 'JAVA_LIBRARY', partitions: [scope], enabledRules: [],
             taskRoles: [(PRODUCER): 'GUARD_INPUT'], factBindings: [(ClassSurface.CLASSES.producerId()):
                 [scope + [task: PRODUCER, schemaId: ClassSurface.CLASSES.schemaId()]]]])
        def manifest = ModuleRuleBindings.Manifest.read(directory, MODULE)
        def raw = directory.resolve('compiled')
        def snapshot = directory.resolve("build-guards/classes/${PRODUCER}/MAIN/PRODUCTION")
        def name = PreWeaveClassInput.name
        def entry = name.replace('.', '/') + '.class'
        [raw, snapshot].each { root ->
            def file = root.resolve(entry)
            Files.createDirectories(file.parent)
            PreWeaveClassInput.getResourceAsStream('/' + entry).withCloseable { Files.copy(it, file) }
        }
        def partition = new Partition(InputKind.CLASS_FILES, PARTITION)
        def adapter = ServiceLoader.load(ModuleGuardHost.InputAdapter, getClass().classLoader).find { it.input() == partition.input() }
        def expected = PreWeaveClassInput.binaryNames(Set.of(raw.toFile()))

        when:
        def inventory = adapter.inventory(directory, manifest, manifest.partitions().first(), [(partition): expected])
        def observed = adapter.read(directory, directory, manifest, partition, null, expected)

        then:
        verifyAll {
            inventory == [(partition): Set.of(name)]
            observed.targets() == expected
            observed.context().model().view(ClassSurface.CLASSES.valueType()).get(name).source.get().uri.toString().startsWith(snapshot.toUri().toString())
            observed.context().symbols().resolve(SymbolKind.TYPE, 'absent.Type').empty
        }
    }

    def 'a raw snapshot identifies the exact caller of a field read and a bootstrap target with its overload descriptor'() {
        given:
        def scope = [input: InputKind.CLASS_FILES, sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
        GuardReportJson.write(directory.resolve('config/build-guards/module.json'),
            [schemaVersion: 1, module: MODULE, moduleRole: 'JAVA_LIBRARY', partitions: [scope], enabledRules: [],
             taskRoles: [(PRODUCER): 'GUARD_INPUT'], factBindings: [(BytecodeReferences.KEY.producerId()):
                 [scope + [task: PRODUCER, schemaId: BytecodeReferences.KEY.schemaId()]]]])
        def manifest = ModuleRuleBindings.Manifest.read(directory, MODULE)
        def name = MemberSites.name
        def path = name.replace('.', '/') + '.class'
        def snapshot = directory.resolve("build-guards/classes/${PRODUCER}/MAIN/PRODUCTION").resolve(path)
        Files.createDirectories(snapshot.parent)
        MemberSites.getResourceAsStream('/' + path).withCloseable { Files.copy(it, snapshot) }
        def partition = new Partition(InputKind.CLASS_FILES, PARTITION)
        def adapter = ServiceLoader.load(ModuleGuardHost.InputAdapter, getClass().classLoader).find { it.providedFacts().contains(BytecodeReferences.KEY) }

        when:
        def model = adapter.read(directory, directory, manifest, partition, null, Set.of(name)).context().model()
        def references = model.view(BytecodeReferences).references()

        then:
        def direct = references.findAll { it.site().canonicalKey() == name + '#direct()I' }*.target()*.canonicalKey()
        def indirect = references.findAll { it.site().canonicalKey() == name + '#indirect()Ljava/util/function/ToIntFunction;' }*.target()*.canonicalKey()
        verifyAll {
            direct == [name + '#countI']
            indirect.findAll { it.startsWith('java.lang.Integer#') } == ['java.lang.Integer#parseInt(Ljava/lang/String;)I']
            indirect.count { it.startsWith('java.lang.invoke.LambdaMetafactory#metafactory(') } == 1
            !indirect.contains(name + '#countI')
        }
    }

    def 'raw outputs containing the same binary twice cannot form an inventory'() {
        given:
        def roots = ['first', 'second'].collect { Files.createDirectories(directory.resolve(it)) }
        roots.each { Files.createFile(it.resolve('Duplicated.class')) }

        when:
        PreWeaveClassInput.binaryNames(roots*.toFile().toSet())

        then:
        thrown(IllegalStateException)
    }
}
