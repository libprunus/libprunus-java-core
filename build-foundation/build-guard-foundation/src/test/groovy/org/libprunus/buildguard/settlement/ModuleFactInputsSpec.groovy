package org.libprunus.buildguard.settlement

import java.nio.file.Path
import java.util.function.Function
import org.libprunus.buildguard.javasource.NativeEnumCases
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.rule.CheckContext
import org.libprunus.buildguard.rule.Finding
import org.libprunus.buildguard.rule.OccurrenceKind
import org.libprunus.buildguard.rule.RuleResult
import org.libprunus.buildguard.rule.StaticCheckSeverity
import org.libprunus.buildguard.source.ClassSurface
import org.libprunus.buildguard.source.DeclarationOrigins
import org.libprunus.buildguard.source.FactKey
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.InputView
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.PartitionFacts.Partition
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.Symbol
import org.libprunus.buildguard.source.SymbolIndex
import org.libprunus.buildguard.source.SymbolKind
import org.libprunus.buildguard.table.ModuleTableBindings
import org.libprunus.buildguard.table.ModuleTableBindings.FactBinding
import org.libprunus.buildguard.wiring.ModuleRuleBindings
import spock.lang.Specification
import spock.lang.TempDir

class ModuleFactInputsSpec extends Specification {

    private static final FactBinding BINDING = new FactBinding(InputKind.CLASS_FILES, SourceSetRole.MAIN,
        Origin.PRODUCTION, 'compileJava', DeclarationOrigins.FACT.schemaId())

    @TempDir Path directory

    def setup() {
        def partition = [input: 'CLASS_FILES', sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
        GuardReportJson.write(directory.resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':sample', moduleRole: 'JAVA_LIBRARY', partitions: [partition],
            enabledRules: [], taskRoles: [compileJava: 'COMPILE'],
            factBindings: [(DeclarationOrigins.FACT.producerId()): [partition + [task: 'compileJava',
                schemaId: DeclarationOrigins.FACT.schemaId()]]]])
    }

    def "A fact without a binding in the module declaration cannot be collected"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        when:
        inputs.collect(ClassSurface.CLASSES, [(BINDING): context(':sample')], { values -> values.first() } as Function)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Incomplete production task mapping for ')
    }

    def "A bound fact observed on no partition cannot be collected"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        when:
        inputs.collect(DeclarationOrigins.FACT, [:], { values -> values.first() } as Function)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Incomplete production task mapping for ')
    }

    def "A bound fact observed on a binding the module does not declare cannot be collected"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)
        def other = new FactBinding(InputKind.CLASS_FILES, SourceSetRole.MAIN, Origin.PRODUCTION, 'other',
            DeclarationOrigins.FACT.schemaId())

        when:
        inputs.collect(DeclarationOrigins.FACT, [(other): context(':sample')], { values -> values.first() } as Function)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Incomplete production task mapping for ')
    }

    def "A fact observed by a context of another module is refused before it is read"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        when:
        inputs.collect(DeclarationOrigins.FACT, [(BINDING): context(':other')], { values -> values.first() } as Function)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Wrong module, source set or duplicate fact in ')
    }

    def "A fact that the module does not bind is refused when collected from partition contexts"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        when:
        inputs.collect(ClassSurface.CLASSES, [:], { key, partitions, values -> values.first() } as ModuleFactInputs.Merger)

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Missing module fact binding for ')
    }

    def "A bound fact without the context of its partition is refused naming the partition"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        when:
        inputs.collect(DeclarationOrigins.FACT, [:], { key, partitions, values -> values.first() } as ModuleFactInputs.Merger)

        then:
        def failure = thrown(NullPointerException)
        failure.message.startsWith('Missing partition ')
    }

    def "Native compiler results are not requested when no rule requires them"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        expect:
        inputs.nativeResults([], [:]) == [:]
    }

    def "Native compiler results gather the findings of every bound partition into one result"() {
        given:
        def inputs = nativeInputs()
        def main = nativeContext(':sample', InputKind.JAVA_SOURCE, SourceSetRole.MAIN, [nativeFinding('Main.java')])
        def test = nativeContext(':sample', InputKind.JAVA_SOURCE, SourceSetRole.TEST, [nativeFinding('Test.java')])

        when:
        def results = inputs.nativeResults(closedBranch(), [
            (new Partition(InputKind.JAVA_SOURCE, 'MAIN/PRODUCTION/compileJava')): main,
            (new Partition(InputKind.JAVA_SOURCE, 'TEST/TEST/compileTestJava')): test])

        then:
        verifyAll {
            results.keySet() == [NativeEnumCases.ID] as Set
            results[NativeEnumCases.ID].ruleId() == NativeEnumCases.ID
            results[NativeEnumCases.ID].findings()*.symbol()*.canonicalKey().sort() == ['Main.java', 'Test.java']
        }
    }

    def "A completed compile on every bound partition leaves the native result without findings"() {
        given:
        def inputs = nativeInputs()
        def main = nativeContext(':sample', InputKind.JAVA_SOURCE, SourceSetRole.MAIN, [])
        def test = nativeContext(':sample', InputKind.JAVA_SOURCE, SourceSetRole.TEST, [])

        when:
        def results = inputs.nativeResults(closedBranch(), [
            (new Partition(InputKind.JAVA_SOURCE, 'MAIN/PRODUCTION/compileJava')): main,
            (new Partition(InputKind.JAVA_SOURCE, 'TEST/TEST/compileTestJava')): test])

        then:
        results == [(NativeEnumCases.ID): new RuleResult(NativeEnumCases.ID, [])]
    }

    def "A rule requiring native results is refused when the module binds none"() {
        given:
        def inputs = new ModuleFactInputs(directory, ':sample', [] as Set)

        when:
        inputs.nativeResults(closedBranch(), [:])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Missing native compiler results'
    }

    def "A native result read from a context of another module, input or source set is refused"() {
        given:
        def inputs = nativeInputs()
        def foreign = nativeContext(module, input, sourceSet, [])
        def own = nativeContext(':sample', InputKind.JAVA_SOURCE, SourceSetRole.TEST, [])

        when:
        inputs.nativeResults(closedBranch(), [
            (new Partition(InputKind.JAVA_SOURCE, 'MAIN/PRODUCTION/compileJava')): foreign,
            (new Partition(InputKind.JAVA_SOURCE, 'TEST/TEST/compileTestJava')): own])

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Wrong native compiler partition ')

        where:
        module     | input                 | sourceSet
        ':other'   | InputKind.JAVA_SOURCE | SourceSetRole.MAIN
        ':sample'  | InputKind.CLASS_FILES | SourceSetRole.MAIN
        ':sample'  | InputKind.JAVA_SOURCE | SourceSetRole.TEST
    }

    def "The merger is told the partitions a fact was collected from and the values read from them"() {
        given:
        def key = new FactKey(InputKind.CLASS_FILES, 'custom-facts', 'custom-facts/v1', String)
        def partition = [input: 'CLASS_FILES', sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
        GuardReportJson.write(directory.resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':sample', moduleRole: 'JAVA_LIBRARY', partitions: [partition],
            enabledRules: [], taskRoles: [compileJava: 'COMPILE'],
            factBindings: [(key.producerId()): [partition + [task: 'compileJava', schemaId: key.schemaId()]]]])
        def inputs = new ModuleFactInputs(directory, ':sample', [key] as Set)
        def view = Stub(InputView) { view(String) >> 'value' }
        def context = new CheckContext(':sample', InputKind.CLASS_FILES, Optional.of(SourceSetRole.MAIN),
            Optional.empty(), view, null, { kind, token -> Optional.empty() } as SymbolIndex)
        def seen = []
        def merger = { merged, partitions, values -> seen << [partitions, values]; values.first() } as ModuleFactInputs.Merger

        when:
        def merged = inputs.collect(key, [(new Partition(InputKind.CLASS_FILES, 'MAIN/PRODUCTION/compileJava')): context], merger).complete()

        then:
        verifyAll {
            merged == 'value'
            seen == [[[new Partition(InputKind.CLASS_FILES, 'MAIN/PRODUCTION/compileJava')] as Set, ['value']]]
        }
    }

    private ModuleFactInputs nativeInputs() {
        def rows = [[sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava'],
                    [sourceSet: 'TEST', origin: 'TEST', task: 'compileTestJava']].collect {
            it + [input: 'JAVA_SOURCE', schemaId: NativeEnumCases.ID + '/v1']
        }
        GuardReportJson.write(directory.resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':sample', moduleRole: 'JAVA_LIBRARY',
            partitions: rows.collect { [input: it.input, sourceSet: it.sourceSet, origin: it.origin, task: it.task] },
            enabledRules: [], taskRoles: [compileJava: 'COMPILE', compileTestJava: 'COMPILE'],
            factBindings: [(NativeEnumCases.ID): rows]])
        new ModuleFactInputs(directory, ':sample', [] as Set)
    }

    private List closedBranch() {
        new ModuleRuleBindings(['closed-branch'], getClass().classLoader).selected().values().toList()
    }

    private static Finding nativeFinding(String path) {
        new Finding(NativeEnumCases.ID, StaticCheckSeverity.ERROR, new Symbol(SymbolKind.PATH, path),
            new OccurrenceKind(NativeEnumCases.ID), Optional.empty(), 'Missing case')
    }

    private CheckContext nativeContext(String module, InputKind input, SourceSetRole sourceSet, List findings) {
        def view = Stub(InputView) { view(NativeEnumCases) >> new NativeEnumCases(new RuleResult(NativeEnumCases.ID, findings)) }
        new CheckContext(module, input, Optional.of(sourceSet), Optional.empty(), view, null,
            { kind, key -> Optional.empty() } as SymbolIndex)
    }

    private static CheckContext context(String module) {
        new CheckContext(module, InputKind.CLASS_FILES, Optional.of(SourceSetRole.MAIN), Optional.empty(),
            null, null, { kind, key -> Optional.empty() } as SymbolIndex)
    }
}
