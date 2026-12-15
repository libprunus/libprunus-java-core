package org.libprunus.buildguard.table

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.SourceSetRole
import spock.lang.Specification
import spock.lang.TempDir

class ModuleTableBindingsSpec extends Specification {

    private static final Map PARTITION = [input: 'TEXT_BUILD', sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
    private static final TableRequirement RULE_DATA = new TableRequirement(TableRole.RULE_DATA, TableKind.RULE_DATA, 1)

    @TempDir Path directory
    @TempDir Path outside

    def "A module without a declaration file has neither fact bindings nor tables"() {
        expect:
        ModuleTableBindings.facts(directory, ':sample') == [:]
        ModuleTableBindings.find(directory, ':sample', RULE_DATA).isEmpty()
    }

    def "A declaration without fact bindings or table bindings yields none"() {
        given:
        writeModule()

        expect:
        ModuleTableBindings.facts(directory, ':sample') == [:]
        ModuleTableBindings.find(directory, ':sample', RULE_DATA).isEmpty()
    }

    def "Fact bindings are returned with the partition key of their task"() {
        given:
        writeModule(factBindings: [parser: [row()]])

        when:
        def facts = ModuleTableBindings.facts(directory, ':sample')

        then:
        verifyAll {
            facts.keySet() == ['parser'] as Set
            facts.parser.size() == 1
            facts.parser.first() == new ModuleTableBindings.FactBinding(InputKind.TEXT_BUILD, SourceSetRole.MAIN,
                Origin.PRODUCTION, 'compileJava', 'facts/v1')
            facts.parser.first().partitionKey() == 'MAIN/PRODUCTION/compileJava'
        }
    }

    def "Fact bindings that are empty, duplicated or unmapped are refused with the reason"() {
        given:
        writeModule(factBindings: [sample: rows])

        when:
        ModuleTableBindings.facts(directory, ':sample')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message

        where:
        rows                       || message
        []                         || 'Empty or duplicate fact mapping for sample'
        [row(), row()]             || 'Empty or duplicate fact mapping for sample'
        [row(origin: 'TEST')]      || 'Unmapped production task or partition for sample'
        [row(task: 'missing')]     || 'Unmapped production task or partition for sample'
        [row(schemaId: ' ')]       || 'Unmapped production task or partition for sample'
    }

    def "A blank fact mapping id is refused"() {
        given:
        writeModule(factBindings: [' ': [row()]])

        when:
        ModuleTableBindings.facts(directory, ':sample')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.startsWith('Empty or duplicate fact mapping for')
    }

    def "A declaration of another module, version or without a role is refused"() {
        given:
        writeModule(overrides)

        when:
        ModuleTableBindings.facts(directory, ':sample')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid module binding for :sample'

        where:
        overrides << [[module: ':other'], [schemaVersion: 2], [moduleRole: null]]
    }

    def "A table is found by role when its kind and version match and is absent otherwise"() {
        given:
        writeModule(tableBindings: [RULE_DATA: [kind: 'RULE_DATA', schemaVersion: 1, inline: [limit: 3]]])

        when:
        def found = ModuleTableBindings.find(directory, ':sample', RULE_DATA)
        def other = ModuleTableBindings.find(directory, ':sample',
            new TableRequirement(TableRole.PROJECT, TableKind.PROJECT, 1))

        then:
        verifyAll {
            found.orElseThrow().read(directory, Map) == [limit: 3]
            other.isEmpty()
        }
    }

    def "A table bound with another kind is refused naming its role"() {
        given:
        writeModule(tableBindings: [RULE_DATA: [kind: 'PROJECT', schemaVersion: 1, inline: [:]]])

        when:
        ModuleTableBindings.find(directory, ':sample', RULE_DATA)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Wrong table schema for RULE_DATA'
    }

    def "A table binding names exactly one of a managed file or an inline table and a task needs a file"() {
        when:
        new ModuleTableBindings.Binding(TableKind.RULE_DATA, 1, file, task, inline)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Expected one managed file, task output or inline table'

        where:
        file        | task   | inline
        null        | null   | null
        'rules.json'| null   | [:]
        null        | 'emit' | [:]
        ' '         | ' '    | null
    }

    def "A table binding reads its inline table or its managed file"() {
        given:
        GuardReportJson.write(directory.resolve('tables/rules.json'), [limit: 5])
        def inlineBinding = new ModuleTableBindings.Binding(TableKind.RULE_DATA, 1, null, null, [limit: 3])
        def fileBinding = new ModuleTableBindings.Binding(TableKind.RULE_DATA, 1, 'tables/rules.json', null, null)

        expect:
        inlineBinding.read(directory, Map) == [limit: 3]
        fileBinding.read(directory, Map) == [limit: 5]
    }

    def "A managed path stays relative to the module root"() {
        expect:
        ModuleTableBindings.managed(directory, 'config/build-guards/module.json') ==
            directory.toAbsolutePath().normalize().resolve('config/build-guards/module.json')
    }

    def "A managed path that is blank, absolute, unnormalized or leaving the root is refused"() {
        when:
        ModuleTableBindings.managed(directory, file)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Expected a module-relative table path'

        where:
        file << ['', ' ', '/etc/guard.json', '../guard.json', 'a/../guard.json', 'a/./guard.json']
    }

    def "A managed path through a link that leaves the module root is refused"() {
        given:
        Files.createSymbolicLink(directory.resolve('escape'), outside)

        when:
        ModuleTableBindings.managed(directory, 'escape/guard.json')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Table path leaves its module'
    }

    private void writeModule(Map overrides = [:]) {
        GuardReportJson.write(directory.resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':sample', moduleRole: 'JAVA_LIBRARY', partitions: [PARTITION],
            enabledRules: [], taskRoles: [compileJava: 'COMPILE']] + overrides)
    }

    private static Map row(Map overrides = [:]) {
        PARTITION + [task: 'compileJava', schemaId: 'facts/v1'] + overrides
    }
}
