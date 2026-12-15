package org.libprunus.buildguard.wiring

import org.codehaus.groovy.control.CompilerConfiguration
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testfixtures.internal.ProjectBuilderImpl
import org.libprunus.buildguard.javasource.NativeEnumCases
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.settlement.JvmFactProducers
import org.libprunus.buildguard.source.CompilerFacts
import org.libprunus.buildguard.source.CompilerFragment
import org.libprunus.buildguard.source.FactKey
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.PartitionFacts.Partition
import org.libprunus.buildguard.source.SourcePosition
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.SymbolKind
import org.libprunus.buildguard.text.GuardGroovyCustomizer
import spock.lang.Specification
import spock.lang.TempDir

class GroovyCompilerInputAdapterSpec extends Specification {
    @TempDir File root

    private static final String KEY = 'TEST/TEST/compileTestGroovy'
    private static final String FRAGMENT = "build-guards/fragments/${KEY}/groovyc.json"

    def project

    def setup() {
        project = ProjectBuilder.builder().withProjectDir(root).build()
        project.pluginManager.apply('groovy')
    }

    def cleanup() {
        // ProjectBuilder exposes no public teardown for the project's services.
        ProjectBuilderImpl.stop(project)
    }

    def 'installing hooks the bound Groovy compilation, wires its fragment into settlement and leaves other sources out'() {
        given:
        bind()
        write('src/test/groovy/Sample.groovy', 'class Sample {}')
        write('src/test/groovy/Helper.java', 'class Helper {}')
        def groovyJar = new File(groovy.lang.GroovyObject.protectionDomain.codeSource.location.toURI())
        project.tasks.named('compileTestGroovy') { it.groovyClasspath = project.files(groovyJar) }
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)

        when:
        GroovyCompilerInputAdapter.install(project, manifest(), host)
        def compile = project.tasks.getByName('compileTestGroovy')
        def settle = host.get()
        def fragment = project.layout.buildDirectory.file(FRAGMENT).get().asFile
        def script = project.layout.buildDirectory.file("build-guards/compiler-scripts/${KEY}/guard.groovy").get().asFile

        then:
        verifyAll {
            compile.groovyOptions.configurationScriptFile.get().asFile == script
            compile.groovyClasspath.files.containsAll([groovyJar, location(GuardGroovyCustomizer), location(tools.jackson.databind.json.JsonMapper)])
            !compile.options.incremental
            compile.outputs.files.files.contains(fragment)
            compile.taskDependencies.getDependencies(compile)*.name.contains('writeGuardCompilerScriptCompileTestGroovy')
            settle.groovySources.get().keySet() == [KEY] as Set
            settle.groovySources.get()[KEY].files.files*.name == ['Sample.groovy']
            settle.taskDependencies.getDependencies(settle).contains(compile)
            settle.inputs.files.files.contains(fragment)
            settle.compilerSources.get().isEmpty()
        }
    }

    def 'the written compiler script registers the customizer for the module, fragment and task identity'() {
        given:
        bind()
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)
        GroovyCompilerInputAdapter.install(project, manifest(), host)
        def writer = project.tasks.getByName('writeGuardCompilerScriptCompileTestGroovy')
        def fragment = project.layout.buildDirectory.file(FRAGMENT).get().asFile.toURI().toASCIIString()

        when:
        writer.write()
        def script = writer.script.get().asFile
        def configuration = new CompilerConfiguration()
        new GroovyShell(getClass().classLoader, new Binding([configuration: configuration])).evaluate(script)

        then:
        verifyAll {
            script.text == "configuration.addCompilationCustomizers(new ${GuardGroovyCustomizer.name}('${root.toPath().toUri().toASCIIString()}', '${fragment}', ':compileTestGroovy'))\n"
            configuration.compilationCustomizers.size() == 1
            configuration.compilationCustomizers.first() instanceof GuardGroovyCustomizer
        }
    }

    def 'script literals keep quotes and backslashes of a path from ending the string early'() {
        expect:
        GroovyCompilerInputAdapter.CompilerScript.literal(value) == quoted

        where:
        value        || quoted
        'plain'      || "'plain'"
        "it's"       || "'it\\'s'"
        'back\\slash' || "'back\\\\slash'"
    }

    def 'a compilation that already has a configuration script is refused rather than replaced'() {
        given:
        bind()
        project.tasks.named('compileTestGroovy') { it.groovyOptions.configurationScript = new File(root, 'own.groovy') }
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)
        GroovyCompilerInputAdapter.install(project, manifest(), host)

        when:
        project.tasks.getByName('compileTestGroovy')

        then:
        def failure = thrown(Exception)
        causes(failure).any { it.message == 'The Groovy compiler configuration script of :compileTestGroovy is already in use' }
    }

    def 'a Groovy binding that is not a text build input is refused'() {
        given:
        bind(InputKind.JAVA_SOURCE)
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)

        when:
        GroovyCompilerInputAdapter.install(project, manifest(), host)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid Groovy compiler input binding'
        !project.tasks.names.contains('writeGuardCompilerScriptCompileTestGroovy')
    }

    def 'the adapter enumerates only the bound Groovy partition of the requested scope'() {
        given:
        bind()
        def taskInventory = [(new Partition(InputKind.TEXT_BUILD, KEY)): ['src/test/groovy/Sample.groovy'] as Set]

        when:
        def bound = adapter().inventory(root.toPath(), manifest(), scope(SourceSetRole.TEST), taskInventory)
        def other = adapter().inventory(root.toPath(), manifest(), scope(SourceSetRole.MAIN), taskInventory)

        then:
        verifyAll {
            bound == taskInventory
            other.isEmpty()
            adapter().input() == InputKind.TEXT_BUILD
            adapter().providedFacts() == [CompilerFacts.GROOVY] as Set
        }
    }

    def 'reading the fragment publishes the Groovy facts of its sources and no native enum finding'() {
        given:
        bind()
        def position = new SourcePosition('src/test/groovy/Sample.groovy', OptionalInt.of(3), OptionalInt.of(5))
        def facts = new CompilerFacts([new CompilerFacts.Call('java.lang.System', 'currentTimeMillis', [], position)], [])
        GuardReportJson.write(root.toPath().resolve(FRAGMENT), new CompilerFragment(CompilerFacts.GROOVY.schemaId(),
            ':compileTestGroovy', ['src/test/groovy/Sample.groovy': facts]))

        when:
        def observation = adapter().read(root.toPath(), root.toPath(), manifest(), new Partition(InputKind.TEXT_BUILD, KEY), null,
            ['src/test/groovy/Sample.groovy'] as Set)
        def model = observation.context().model()

        then:
        verifyAll {
            observation.targets() == ['src/test/groovy/Sample.groovy'] as Set
            observation.emptyCondition().isEmpty()
            observation.context().input() == InputKind.TEXT_BUILD
            model.view(CompilerFacts).calls()*.member() == ['currentTimeMillis']
            model.view(NativeEnumCases).result().findings().isEmpty()
            model.kind() == InputKind.TEXT_BUILD
            model.capabilities() == [CompilerFacts.GROOVY.producerId()] as Set
            model.nodes()*.kind() == ['source']
            model.nodes()*.enclosingSymbol()*.orElseThrow()*.canonicalKey() == ['src/test/groovy/Sample.groovy']
            model.nodes()*.position()*.isPresent() == [false]
            observation.context().symbols().resolve(SymbolKind.PATH, 'src/test/groovy/Sample.groovy').isPresent()
            !observation.context().symbols().resolve(SymbolKind.PATH, 'src/test/groovy/Other.groovy').isPresent()
            !observation.context().symbols().resolve(SymbolKind.TYPE, 'src/test/groovy/Sample.groovy').isPresent()
        }
    }

    def 'a fragment written by another task is refused'() {
        given:
        bind()
        GuardReportJson.write(root.toPath().resolve(FRAGMENT),
            [schema: CompilerFacts.GROOVY.schemaId(), task: ':other:compileTestGroovy', sources: [:]])

        when:
        adapter().read(root.toPath(), root.toPath(), manifest(), new Partition(InputKind.TEXT_BUILD, KEY), null, [] as Set)

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Mismatched compiler fragment for :compileTestGroovy'
    }

    def 'compiler facts and call projections of several partitions merge into one'() {
        given:
        def left = new CompilerFacts([], [])
        def calls = new JvmFactProducers.Calls([])
        def callsKey = new FactKey(InputKind.TEXT_BUILD, 'test-determinism', 'test-determinism/v1', JvmFactProducers.Calls)

        expect:
        verifyAll {
            adapter().merge(CompilerFacts.GROOVY, [left, left]) == left
            adapter().merge(callsKey, [calls, calls]) == calls
        }
    }

    def 'a projection that is neither compiler facts nor calls is refused'() {
        when:
        adapter().merge(new FactKey(InputKind.TEXT_BUILD, 'other', 'other/v1', String), ['a'])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.startsWith('Unsupported compiler projection ')
    }

    private void bind(InputKind input = InputKind.TEXT_BUILD) {
        def scope = [input: input.name(), sourceSet: 'TEST', origin: 'TEST', task: 'compileTestGroovy']
        GuardReportJson.write(root.toPath().resolve('config/build-guards/module.json'), [schemaVersion: 1, module: ':',
            moduleRole: 'JAVA_LIBRARY', partitions: [scope], enabledRules: [], taskRoles: [compileTestGroovy: 'GROOVY_COMPILE'],
            factBindings: [(CompilerFacts.GROOVY.producerId()): [[input: input.name(), sourceSet: 'TEST', origin: 'TEST',
                task: 'compileTestGroovy', schemaId: CompilerFacts.GROOVY.schemaId()]]]])
    }

    private ModuleRuleBindings.Manifest manifest() {
        ModuleRuleBindings.Manifest.read(root.toPath(), ':')
    }

    private static ModuleRuleBindings.Scope scope(SourceSetRole sourceSet) {
        new ModuleRuleBindings.Scope(InputKind.TEXT_BUILD, sourceSet, sourceSet == SourceSetRole.TEST ? Origin.TEST : Origin.PRODUCTION,
            sourceSet == SourceSetRole.TEST ? 'compileTestGroovy' : 'compileGroovy')
    }

    private static ModuleGuardHost.InputAdapter adapter() {
        ServiceLoader.load(ModuleGuardHost.InputAdapter, GroovyCompilerInputAdapterSpec.classLoader)
            .find { it instanceof GroovyCompilerInputAdapter }
    }

    private static File location(Class type) {
        new File(type.protectionDomain.codeSource.location.toURI())
    }

    private static List<Throwable> causes(Throwable failure) {
        def chain = []
        for (def current = failure; current != null; current = current.cause) {
            chain << current
        }
        chain
    }

    private void write(String name, String text) {
        def file = new File(root, name)
        file.parentFile.mkdirs()
        file.text = text
    }
}
