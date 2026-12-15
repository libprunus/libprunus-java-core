package org.libprunus.buildguard.wiring

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

class GuardRuleBindingsSpec extends Specification {

    @TempDir Path directory

    def "Fact bindings distinguish class surface and declaration origins from the same class index producer"() {
        given:
        def root = java.nio.file.Files.createTempDirectory(directory, 'roles')
        def keys = [org.libprunus.buildguard.source.ClassSurface.CLASSES,
            org.libprunus.buildguard.source.DeclarationOrigins.FACT]
        def partition = [input: 'CLASS_FILES', sourceSet: 'MAIN', origin: 'PRODUCTION', task: 'compileJava']
        org.libprunus.buildguard.report.GuardReportJson.write(root.resolve('config/build-guards/module.json'), [
            schemaVersion: 1, module: ':roles', moduleRole: 'JAVA_LIBRARY', partitions: [partition], enabledRules: [],
            taskRoles: [compileJava: 'COMPILE'], factBindings: ['class-index': keys.collect {
                partition + [schemaId: it.schemaId(), task: 'compileJava']
            }]])
        when:
        def inputs = new org.libprunus.buildguard.settlement.ModuleFactInputs(root, ':roles', [] as Set)
        then:
        inputs.bindings.keySet() == keys.toSet()
    }

    def "JVM discovery binds exactly the selected indexed rule"() {
        given:
        def loader = ModuleRuleBindings.classLoader

        when:
        def registry = new ModuleRuleBindings(['closed-branch'], loader)

        then:
        registry.selected().keySet() == ['closed-branch'] as Set
        registry.selected()['closed-branch'].declaration().settlementInput().name() == 'TEXT_BUILD'
    }

    def "JVM discovery rejects a selection with a #problem"() {
        given:
        def loader = ModuleRuleBindings.classLoader

        when:
        new ModuleRuleBindings(invalidRules, loader)

        then:
        thrown(IllegalStateException)

        where:
        problem          | invalidRules
        'missing rule'   | ['missing-rule']
        'duplicate rule' | ['closed-branch', 'closed-branch']
    }

    def "A selected cross-input rule cannot settle with an absent Java source adapter"() {
        given:
        def type = org.libprunus.buildguard.wiring.ModuleRuleBindings
        def rules = new org.libprunus.buildguard.wiring.ModuleRuleBindings(['closed-branch'], type.classLoader)
        def scope = new org.libprunus.buildguard.wiring.ModuleRuleBindings.Scope(
            org.libprunus.buildguard.source.InputKind.JAVA_SOURCE, org.libprunus.buildguard.source.SourceSetRole.MAIN,
            org.libprunus.buildguard.source.Origin.PRODUCTION, 'compileJava')
        def manifest = new org.libprunus.buildguard.wiring.ModuleRuleBindings.Manifest(1, ':sample',
            org.libprunus.buildguard.table.ModuleRole.JAVA_LIBRARY, [scope], ['closed-branch'], [:], [:], [:])
        when:
        org.libprunus.buildguard.wiring.ModuleGuardHost.settle(directory, directory.resolve('build'), manifest, rules, [], null)
        then:
        def error = thrown(IllegalStateException)
        error.message == 'Missing input adapter JAVA_SOURCE'
    }

    def "Publication provenance rejects an object whose defining source has no observed origin"() {
        when:
        new org.libprunus.buildguard.source.DevelopmentObjects([:], ['entry': ['unknown'] as Set])
        then:
        def error = thrown(IllegalArgumentException)
        error.message.contains('entry')
    }

    def "An unobserved final artifact stays missing from the independently enumerated archive inventory"() {
        given:
        def entry = new org.libprunus.buildguard.source.Symbol(org.libprunus.buildguard.source.SymbolKind.ARCHIVE_ENTRY,
            'main.jar!/META-INF/services/sample.Api')
        when:
        def archive = new org.libprunus.buildguard.source.ArchiveSurface([entry] as Set, [:], [:])
        then:
        !archive.complete()
        archive.expected() == [entry] as Set
    }

    def "Module table lookup rejects a declared data role with the wrong schema version"() {
        given:
        org.libprunus.buildguard.report.GuardReportJson.write(directory.resolve('config/build-guards/module.json'), [
            schemaVersion: 1, module: ':api', moduleRole: 'JAVA_LIBRARY', enabledRules: [], partitions: [], taskRoles: [:],
            tableBindings: [RULE_DATA: [kind: 'RULE_DATA', schemaVersion: 2, inline: [:]]]])
        when:
        org.libprunus.buildguard.table.ModuleTableBindings.find(directory, ':api',
            new org.libprunus.buildguard.rule.surface.DeclaredClassSurface.StaticState()
                .declaration().requiredTables().first())
        then:
        def error = thrown(IllegalArgumentException)
        error.message.contains('Wrong table schema')
    }

    def "Two adapter types claiming the same versioned producer identity cannot bind the module"() {
        given:
        def kind = org.libprunus.buildguard.source.InputKind.TEXT_BUILD
        def keys = [String, Long].collect { new org.libprunus.buildguard.source.FactKey(kind, 'parser-events',
            'ordered-events/v1', it) } as Set
        def scope = [input: 'TEXT_BUILD', sourceSet: 'TEST', origin: 'TEST', task: 'compileJava']
        org.libprunus.buildguard.report.GuardReportJson.write(directory.resolve('config/build-guards/module.json'), [
            schemaVersion: 1, module: ':api', moduleRole: 'JAVA_LIBRARY', enabledRules: [], partitions: [scope],
            taskRoles: [compileJava: 'COMPILE'], factBindings: ['parser-events': [scope + [task: 'compileJava', schemaId: 'ordered-events/v1']]]])
        when:
        new org.libprunus.buildguard.settlement.ModuleFactInputs(directory, ':api', keys)
        then:
        def error = thrown(IllegalArgumentException)
        error.message.contains('ambiguous fact producer parser-events')
    }
}
