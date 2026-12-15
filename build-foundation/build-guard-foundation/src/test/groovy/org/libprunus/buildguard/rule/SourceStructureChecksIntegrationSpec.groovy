package org.libprunus.buildguard.rule

import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.Phases
import org.libprunus.buildguard.javasource.JavaSourceFacts
import org.libprunus.buildguard.settlement.JvmFactProducers
import org.libprunus.buildguard.source.CompilerFacts
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.InputView
import org.libprunus.buildguard.source.PartitionFacts
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.SymbolIndex
import org.libprunus.buildguard.table.ProjectTables
import org.libprunus.buildguard.text.GroovySourceFacts
import org.libprunus.buildguard.wiring.ModuleRuleBindings
import spock.lang.Specification
import spock.lang.TempDir
import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path

class SourceStructureChecksIntegrationSpec extends Specification {
    @TempDir Path directory

    def 'compile-time call facts identify the offending positional call and leave other construction rules clear'() {
        given:
        def file = directory.resolve('Construction.java')
        Files.writeString(file, """class Construction {
            static void record(Object... values) {}
            void use() { record(${arguments}); }
        }""")
        def java = compile(file)
        def ids = ['positional-count', 'positional-adjacent-type', 'positional-null']

        when:
        def results = settle(ids, [(InputKind.JAVA_SOURCE): java])

        then:
        verifyAll {
            results*.ruleId() == ids
            results.collectMany { it.findings() }*.ruleId() == expected
            results.collectMany { it.findings() }*.position()*.get()*.relativePath() == expected.collect { 'Construction.java' }
        }

        where:
        arguments              || expected
        '1,"a",2L,true'        || []
        '1,"a",2L,true,1.5'    || ['positional-count']
        '"a","b"'              || ['positional-adjacent-type']
        '"a",null'             || ['positional-null']
    }

    def 'attributed test timing rejects only the direct clock read in the managed language'() {
        given:
        def javaFile = directory.resolve('ClockUse.java')
        def groovyFile = directory.resolve('ClockUse.groovy')
        Files.writeString(javaFile, "class ClockUse { long read() { return ${javaValue}; } }")
        Files.writeString(groovyFile, "@groovy.transform.CompileStatic class ClockUse { long read() { ${groovyValue} } }")
        def parts = []
        def compilation = new CompilationUnit()
        compilation.addSource(groovyFile.toFile())
        GroovySourceFacts.observe(compilation, directory, { name, part -> parts << part })
        compilation.compile(Phases.INSTRUCTION_SELECTION)

        when:
        def results = settle(['test-determinism'], [(InputKind.JAVA_SOURCE): compile(javaFile),
            (InputKind.TEXT_BUILD): CompilerFacts.merge(parts)])

        then:
        results.collectMany { it.findings() }*.position()*.get()*.relativePath() == expected

        where:
        javaValue                   | groovyValue                 || expected
        '1L'                        | '1L'                        || []
        'System.currentTimeMillis()'| '1L'                        || ['ClockUse.java']
        '1L'                        | 'System.nanoTime()'         || ['ClockUse.groovy']
    }

    private CompilerFacts compile(Path file) {
        def parts = []
        def compiler = ToolProvider.systemJavaCompiler
        compiler.getStandardFileManager(null, null, null).withCloseable { manager ->
            def task = compiler.getTask(null, manager, null, ['-proc:none', '-d', directory.toString()], null, manager.getJavaFileObjects(file.toFile()))
            JavaSourceFacts.observe(task, directory, { name, part -> parts << part })
            assert task.call()
        }
        CompilerFacts.merge(parts)
    }

    private static List settle(List<String> ids, Map sources) {
        def contexts = [:]
        sources.each { kind, source ->
            def partition = new PartitionFacts.Partition(kind, 'test')
            def model = [kind: { kind }, capabilities: { Set.of() }, nodes: { [] }, view: { type -> type.cast(source) }] as InputView
            contexts[partition] = new CheckContext(':sample', kind, Optional.of(SourceSetRole.TEST), Optional.empty(),
                model, [:] as ProjectTables, { k, key -> Optional.empty() } as SymbolIndex)
        }
        def rules = new ModuleRuleBindings(ids, SourceStructureChecksIntegrationSpec.classLoader).selected()
        def facts = [:]
        def bindings = rules.values().collect { rule ->
            rule.declaration().requiredFacts().each { key ->
                def partition = contexts.keySet().find { it.input() == key.input() }
                def projected = JvmFactProducers.registered()[key].read(contexts[partition])
                facts[key] = new PartitionFacts(key, Set.of(partition), [(partition): projected], { it.first() })
            }
            new RuleExecution.Binding(rule, contexts.keySet(), contexts.keySet().find { it.input() == InputKind.JAVA_SOURCE })
        }
        RuleExecution.settle(new RuleExecution.Inputs(':sample', contexts, facts, Set.of(), Set.of(), [:]), bindings)
    }
}
