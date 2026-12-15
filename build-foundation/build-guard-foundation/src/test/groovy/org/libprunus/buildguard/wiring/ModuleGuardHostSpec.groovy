package org.libprunus.buildguard.wiring

import java.nio.file.Path
import org.libprunus.buildguard.rule.CheckContext
import org.libprunus.buildguard.source.FactKey
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.InputView
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.PartitionFacts.Partition
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.SymbolIndex
import org.libprunus.buildguard.table.ModuleRole
import org.libprunus.buildguard.table.ProjectTables
import spock.lang.Specification
import spock.lang.TempDir

class ModuleGuardHostSpec extends Specification {

    private static final String RULE = 'closed-branch'
    private static final ModuleRuleBindings.Scope SCOPE =
        new ModuleRuleBindings.Scope(InputKind.JAVA_SOURCE, SourceSetRole.MAIN, Origin.PRODUCTION, 'compileJava')

    @TempDir Path directory

    def "A rule selected outside the module declaration is refused before any input is read"() {
        given:
        def adapter = adapter(InputKind.JAVA_SOURCE)

        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [SCOPE], []), [adapter], [RULE])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Undeclared rule selection'
        0 * adapter.inventory(*_)
    }

    def "Two adapters of one input kind that enumerate the same partition are refused naming it"() {
        given:
        def partition = new Partition(InputKind.JAVA_SOURCE, 'main')
        def first = adapter(InputKind.JAVA_SOURCE)
        def second = adapter(InputKind.JAVA_SOURCE)
        first.inventory(*_) >> [(partition): ['A.java'] as Set]
        first.read(*_) >> new ModuleGuardHost.Observation(context(), ['A.java'] as Set, Optional.empty(), true)
        second.inventory(*_) >> [(partition): ['A.java'] as Set]
        second.read(*_) >> new ModuleGuardHost.Observation(context(), ['A.java'] as Set, Optional.empty(), true)

        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [SCOPE], [RULE]), [first, second])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Incomplete or ambiguous receipt for ' + partition
    }

    def "Of two adapters of one input kind only the one that enumerates a partition reads it"() {
        given:
        def partition = new Partition(InputKind.JAVA_SOURCE, 'main')
        def idle = adapter(InputKind.JAVA_SOURCE)
        idle.inventory(*_) >> [:]
        def serving = adapter(InputKind.JAVA_SOURCE)
        serving.inventory(*_) >> [(partition): ['A.java'] as Set]
        serving.read(*_) >> new ModuleGuardHost.Observation(context(), ['B.java'] as Set, Optional.empty(), true)

        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [SCOPE], [RULE]), [idle, serving])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Incomplete or ambiguous receipt for ' + partition
        0 * idle.read(*_)
    }

    def "A used scope without an adapter of its input kind is refused naming the kind"() {
        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [SCOPE], [RULE]), [adapter(InputKind.TEXT_BUILD)])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Missing input adapter JAVA_SOURCE'
    }

    def "A fact is merged by the adapter that served its partitions"() {
        given:
        def key = new FactKey(InputKind.JAVA_SOURCE, 'sample', 'sample/v1', String)
        def partition = new Partition(InputKind.JAVA_SOURCE, 'main')
        def serving = adapter(InputKind.JAVA_SOURCE)
        def other = adapter(InputKind.JAVA_SOURCE)
        def merger = ModuleGuardHost.merger([(partition): serving])

        when:
        def merged = merger.merge(key, [partition] as Set, ['left', 'right'])

        then:
        1 * serving.merge(key, ['left', 'right']) >> 'both'
        0 * other.merge(*_)
        merged == 'both'
    }

    def "A fact whose partitions were served by several adapters or none is refused"() {
        given:
        def key = new FactKey(InputKind.JAVA_SOURCE, 'sample', 'sample/v1', String)
        def merger = ModuleGuardHost.merger([
            (new Partition(InputKind.JAVA_SOURCE, 'main')): adapter(InputKind.JAVA_SOURCE),
            (new Partition(InputKind.JAVA_SOURCE, 'other')): adapter(InputKind.JAVA_SOURCE)])

        when:
        merger.merge(key, partitions as Set, ['value'])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Fact partitions are not served by one input adapter'

        where:
        partitions << [
            [new Partition(InputKind.JAVA_SOURCE, 'main'), new Partition(InputKind.JAVA_SOURCE, 'other')],
            [new Partition(InputKind.JAVA_SOURCE, 'test')]
        ]
    }

    def "An adapter providing a fact of another input kind is refused"() {
        given:
        def foreign = new FactKey(InputKind.TEXT_BUILD, 'foreign', 'foreign/v1', String)

        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [], [RULE]), [adapter(InputKind.JAVA_SOURCE, [foreign] as Set)])

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Duplicate or wrong input producer for ')
    }

    def "A rule outside the role of the module is refused naming the rule"() {
        when:
        settle(manifest(ModuleRole.FRONTEND, [], [RULE]), [])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Rule outside module scope closed-branch'
    }

    def "A selected rule without any partition to settle on is refused naming the rule"() {
        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [], [RULE]), [])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Expected one settlement input for closed-branch'
    }

    def "An adapter that enumerates no partition for a used scope is refused"() {
        given:
        def adapter = adapter(InputKind.JAVA_SOURCE)
        adapter.inventory(*_) >> [:]

        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [SCOPE], [RULE]), [adapter])

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Missing expected partitions for ')
        0 * adapter.read(*_)
    }

    def "A receipt whose targets differ from the enumerated inventory is refused"() {
        given:
        def partition = new Partition(InputKind.JAVA_SOURCE, 'main')
        def adapter = adapter(InputKind.JAVA_SOURCE)
        adapter.inventory(*_) >> [(partition): ['A.java'] as Set]
        adapter.read(*_) >> new ModuleGuardHost.Observation(context(), ['B.java'] as Set, Optional.empty(), true)

        when:
        settle(manifest(ModuleRole.JAVA_LIBRARY, [SCOPE], [RULE]), [adapter])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Incomplete or ambiguous receipt for ' + partition
    }

    private List settle(ModuleRuleBindings.Manifest manifest, List adapters, List selected = manifest.selection()) {
        def rules = new ModuleRuleBindings(selected, getClass().classLoader)
        ModuleGuardHost.settle(directory, directory.resolve('build'), manifest, rules, adapters, null)
    }

    private static ModuleRuleBindings.Manifest manifest(ModuleRole role, List partitions, List rules) {
        new ModuleRuleBindings.Manifest(1, ':sample', role, partitions, rules, [:], [:], [:])
    }

    private ModuleGuardHost.InputAdapter adapter(InputKind kind, Set facts = [] as Set) {
        Mock(ModuleGuardHost.InputAdapter) {
            input() >> kind
            providedFacts() >> facts
        }
    }

    private CheckContext context() {
        new CheckContext(':sample', InputKind.JAVA_SOURCE, Optional.of(SourceSetRole.MAIN), Optional.empty(),
            Stub(InputView), Stub(ProjectTables), { kind, key -> Optional.empty() } as SymbolIndex)
    }
}
