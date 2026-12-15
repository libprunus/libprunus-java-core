package org.libprunus.buildguard.text

import java.nio.file.Files
import java.nio.file.Path
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.GroovyBugError
import org.codehaus.groovy.control.Phases
import org.libprunus.buildguard.source.CompilerFacts
import org.libprunus.buildguard.source.CompilerFacts.ArgumentKind
import spock.lang.Specification
import spock.lang.TempDir

class GroovySourceFactsIntegrationSpec extends Specification {
    @TempDir Path directory

    def 'the active Groovy compiler records a typed call and the actual enum dispatch coverage by source file'() {
        given:
        def location = 'src/main/groovy/Sample.groovy'
        def module = directory.resolve('module')
        def source = write(module.resolve(location), '''\
package sample
import groovy.transform.CompileStatic
enum Selection { NORTH, SOUTH }
@CompileStatic
class Sample {
    static String choose(Selection selection) {
        String label = 'catalog'
        switch (selection) {
            case Selection.NORTH: return text(label, null)
            default: return 'unknown'
        }
    }
    static String text(String label, Integer marker) { label }
}
''')
        def compilation = new CompilationUnit()
        def observations = [:]
        GroovySourceFacts.observe(compilation, module, { path, facts -> observations[path] = facts })
        compilation.addSource(source.toFile())

        when:
        compilation.compile(Phases.INSTRUCTION_SELECTION)

        then:
        def facts = observations[location]
        def calls = facts.calls().findAll { it.member() == 'text' }
        verifyAll {
            observations.keySet() == Set.of(location)
            facts.dispatches().size() == 1
            facts.dispatches().first().type() == new CompilerFacts.ClosedType('sample.Selection', Set.of('NORTH', 'SOUTH'))
            facts.dispatches().first().handled() == Set.of('NORTH')
            facts.dispatches().first().hasDefault()
            facts.dispatches().first().position().line().orElseThrow() == 8
            calls*.owner() == ['sample.Sample']
            calls.first().arguments()*.kind() == [ArgumentKind.VALUE, ArgumentKind.BARE_NULL]
            calls.first().position().relativePath() == location
            calls.first().position().line().orElseThrow() == 9
        }
    }

    def 'a source outside the selected module cannot publish facts for that module'() {
        given:
        def module = Files.createDirectory(directory.resolve('module'))
        def sibling = write(directory.resolve('sibling/Sample.groovy'), 'class Sample {}')
        def compilation = new CompilationUnit()
        def observations = [:]
        GroovySourceFacts.observe(compilation, module, { path, facts -> observations[path] = facts })
        compilation.addSource(sibling.toFile())

        when:
        compilation.compile(Phases.INSTRUCTION_SELECTION)

        then:
        def refusal = thrown(GroovyBugError)
        refusal.cause instanceof IllegalArgumentException
        refusal.cause.message == 'Groovy compiler input is outside its module'
        observations.isEmpty()
    }

    def 'a Spock condition that is itself a static call keeps the called owner, member and position'() {
        given:
        def location = 'src/test/groovy/Waiting.groovy'
        def module = directory.resolve('module')
        def source = write(module.resolve(location), '''\
import spock.lang.Specification
class Waiting extends Specification {
    def 'waits'() {
        when:
        def now = System.currentTimeMillis()

        then:
        Thread.sleep(1)
    }
}
''')
        def compilation = new CompilationUnit()
        def observations = [:]
        GroovySourceFacts.observe(compilation, module, { path, facts -> observations[path] = facts })
        compilation.addSource(source.toFile())

        when:
        compilation.compile(Phases.INSTRUCTION_SELECTION)

        then:
        def calls = observations[location].calls().findAll { it.member() in ['currentTimeMillis', 'sleep'] }
        verifyAll {
            calls*.owner().sort() == ['java.lang.System', 'java.lang.Thread']
            calls.find { it.member() == 'sleep' }.position().line().orElseThrow() == 8
            calls.find { it.member() == 'sleep' }.arguments()*.kind() == [ArgumentKind.VALUE]
            calls.find { it.member() == 'currentTimeMillis' }.position().line().orElseThrow() == 5
        }
    }

    def 'statically imported calls and the calls nested in their arguments are all recorded with their owners'() {
        given:
        def location = 'src/main/groovy/Imported.groovy'
        def module = directory.resolve('module')
        def source = write(module.resolve(location), '''\
import static java.lang.System.currentTimeMillis
class Imported {
    long stamp() { Math.max(currentTimeMillis(), System.nanoTime()) }
}
''')
        def compilation = new CompilationUnit()
        def observations = [:]
        GroovySourceFacts.observe(compilation, module, { path, facts -> observations[path] = facts })
        compilation.addSource(source.toFile())

        when:
        compilation.compile(Phases.INSTRUCTION_SELECTION)

        then:
        def calls = observations[location].calls()
        verifyAll {
            calls*.owner().sort() == ['java.lang.Math', 'java.lang.System', 'java.lang.System']
            calls*.member().sort() == ['currentTimeMillis', 'max', 'nanoTime']
            calls.find { it.member() == 'max' }.arguments()*.kind() == [ArgumentKind.VALUE, ArgumentKind.VALUE]
            calls.every { it.position().line().orElseThrow() == 3 }
        }
    }

    private static Path write(Path source, String text) {
        Files.createDirectories(source.parent)
        Files.writeString(source, text)
    }
}
