package org.libprunus.buildguard.wiring

import java.nio.file.Path
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.TaskRole
import org.libprunus.buildguard.table.ModuleRole
import org.libprunus.buildguard.table.ModuleTableBindings
import spock.lang.Specification
import spock.lang.TempDir

class ModuleRuleBindingsSpec extends Specification {

    private static final ModuleRuleBindings.Scope SCOPE =
        new ModuleRuleBindings.Scope(InputKind.CLASS_FILES, SourceSetRole.MAIN, Origin.PRODUCTION, 'compileJava')

    @TempDir Path directory

    def "A manifest keeps its declared rules and treats an absent rule list as no selection"() {
        when:
        def selected = manifest(1, ':sample', ModuleRole.JAVA_LIBRARY, [SCOPE], ['production-static-state', 'array-signature-boundary'])
        def unselected = manifest(1, ':sample', ModuleRole.JAVA_LIBRARY, [SCOPE], null)

        then:
        verifyAll {
            selected.selection() == ['production-static-state', 'array-signature-boundary']
            unselected.selection() == []
            selected.partitions() == [SCOPE]
        }
    }

    def "A manifest with another schema version, a blank module or no role is refused"() {
        when:
        manifest(version, module, role, [], [])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid guard module declaration'

        where:
        version | module   | role
        2       | ':sample'| ModuleRole.JAVA_LIBRARY
        1       | ' '      | ModuleRole.JAVA_LIBRARY
        1       | ':sample'| null
    }

    def "A manifest with a repeated partition, a repeated rule or a blank rule is refused"() {
        when:
        manifest(1, ':sample', ModuleRole.JAVA_LIBRARY, partitions, rules)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Duplicate partition or invalid rule selection for :sample'

        where:
        partitions       | rules
        [SCOPE, SCOPE]   | []
        []               | ['production-static-state', 'production-static-state']
        []               | [' ']
    }

    def "A manifest is read from the module file of the named module"() {
        given:
        write(module: ':sample')

        when:
        def manifest = ModuleRuleBindings.Manifest.read(directory, ':sample')

        then:
        verifyAll {
            manifest.module() == ':sample'
            manifest.moduleRole() == ModuleRole.JAVA_LIBRARY
            manifest.selection() == ['production-static-state']
            manifest.taskRoles().keySet() == ['compileJava'] as Set
        }
    }

    def "A manifest of another module is refused naming that module"() {
        given:
        write(module: ':other')

        when:
        ModuleRuleBindings.Manifest.read(directory, ':sample')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Wrong guard module :other'
    }

    def "No enabled rule discovers nothing and a selected rule is bound exactly once"() {
        when:
        def none = new ModuleRuleBindings([], getClass().classLoader)
        def one = new ModuleRuleBindings(['production-static-state', 'array-signature-boundary'], getClass().classLoader)

        then:
        verifyAll {
            none.selected().isEmpty()
            one.selected().keySet() == ['production-static-state', 'array-signature-boundary'] as Set
            one.selected().values()*.id() == ['production-static-state', 'array-signature-boundary']
        }
    }

    def "The selection of bound rules cannot be modified"() {
        given:
        def bindings = new ModuleRuleBindings(['production-static-state'], getClass().classLoader)

        when:
        bindings.selected().remove('production-static-state')

        then:
        thrown(UnsupportedOperationException)
        bindings.selected().keySet() == ['production-static-state'] as Set
    }

    def "An input is needed when an enabled rule reads it or a rule is unknown"() {
        expect:
        ModuleRuleBindings.needsInput(enabled, input) == needed

        where:
        enabled                                | input                 || needed
        ['production-static-state']            | InputKind.CLASS_FILES || true
        ['production-static-state']            | InputKind.ARCHIVE     || false
        []                                     | InputKind.CLASS_FILES || false
        ['production-static-state', 'unknown'] | InputKind.ARCHIVE     || true
    }

    def "A task role is needed when an enabled rule reads it or a rule is unknown"() {
        expect:
        ModuleRuleBindings.needsTaskRole(enabled, role) == needed

        where:
        enabled                                | role                    || needed
        ['closed-branch']                      | TaskRole.GROOVY_COMPILE || true
        ['production-static-state']            | TaskRole.GROOVY_COMPILE || false
        []                                     | TaskRole.GROOVY_COMPILE || false
        ['production-static-state', 'unknown'] | TaskRole.GROOVY_COMPILE || true
    }

    private void write(Map overrides) {
        GuardReportJson.write(directory.resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':sample', moduleRole: 'JAVA_LIBRARY', partitions: [],
            enabledRules: ['production-static-state'], taskRoles: [compileJava: 'COMPILE']] + overrides)
    }

    private static ModuleRuleBindings.Manifest manifest(int version, String module, ModuleRole role, List partitions,
        List rules) {
        new ModuleRuleBindings.Manifest(version, module, role, partitions, rules, [:], [:], [:])
    }
}
