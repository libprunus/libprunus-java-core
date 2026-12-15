package org.libprunus.buildguard.text

import java.nio.file.Files
import java.nio.file.Path
import org.codehaus.groovy.GroovyBugError
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.Phases
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.CompilerFacts
import org.libprunus.buildguard.source.CompilerFragment
import spock.lang.Specification
import spock.lang.TempDir

class GuardGroovyCustomizerSpec extends Specification {
    @TempDir Path directory

    private static final String TASK = ':sample:compileTestGroovy'

    def 'one fragment lists every source of the compilation with its calls once class generation is reached'() {
        given:
        def module = directory.resolve('module')
        def clock = write(module.resolve('src/test/groovy/Clock.groovy'), 'class Clock { long now() { System.currentTimeMillis() } }')
        def empty = write(module.resolve('src/test/groovy/Empty.groovy'), 'class Empty {}')
        def fragment = directory.resolve('build/groovyc.json')
        def compilation = compilation(module, fragment)
        compilation.addSource(clock.toFile())
        compilation.addSource(empty.toFile())

        when:
        compilation.compile(Phases.CLASS_GENERATION)

        then:
        def written = GuardReportJson.read(fragment, CompilerFragment)
        verifyAll {
            written.schema() == CompilerFacts.GROOVY.schemaId()
            written.task() == TASK
            written.sources().keySet() == Set.of('src/test/groovy/Clock.groovy', 'src/test/groovy/Empty.groovy')
            written.sources()['src/test/groovy/Clock.groovy'].calls()*.owner() == ['java.lang.System']
            written.sources()['src/test/groovy/Clock.groovy'].calls()*.member() == ['currentTimeMillis']
            written.sources()['src/test/groovy/Empty.groovy'].calls().isEmpty()
        }
    }

    def 'no fragment exists before every source has reported'() {
        given:
        def module = directory.resolve('module')
        def source = write(module.resolve('Sample.groovy'), 'class Sample {}')
        def fragment = directory.resolve('build/groovyc.json')
        def compilation = compilation(module, fragment)
        compilation.addSource(source.toFile())

        when:
        compilation.compile(Phases.INSTRUCTION_SELECTION)

        then:
        !Files.exists(fragment)
    }

    def 'a source outside the module publishes no fragment'() {
        given:
        def module = Files.createDirectory(directory.resolve('module'))
        def sibling = write(directory.resolve('sibling/Sample.groovy'), 'class Sample {}')
        def fragment = directory.resolve('build/groovyc.json')
        def compilation = compilation(module, fragment)
        compilation.addSource(sibling.toFile())

        when:
        compilation.compile(Phases.CLASS_GENERATION)

        then:
        def refusal = thrown(GroovyBugError)
        refusal.cause.message == 'Groovy compiler input is outside its module'
        !Files.exists(fragment)
    }

    private CompilationUnit compilation(Path module, Path fragment) {
        def configuration = new CompilerConfiguration()
        configuration.addCompilationCustomizers(
            new GuardGroovyCustomizer(module.toUri().toASCIIString(), fragment.toUri().toASCIIString(), TASK))
        new CompilationUnit(configuration)
    }

    private static Path write(Path source, String text) {
        Files.createDirectories(source.parent)
        Files.writeString(source, text)
    }
}
