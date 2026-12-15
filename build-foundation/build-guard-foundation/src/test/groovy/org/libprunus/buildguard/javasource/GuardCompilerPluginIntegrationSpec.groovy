package org.libprunus.buildguard.javasource

import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.CompilerFacts
import org.libprunus.buildguard.source.InputKind
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.PartitionFacts.Partition
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.wiring.ModuleGuardHost
import org.libprunus.buildguard.wiring.ModuleRuleBindings
import spock.lang.Specification
import spock.lang.TempDir

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path

class GuardCompilerPluginIntegrationSpec extends Specification {
    @TempDir Path directory
    private static final String MODULE = ':sample'
    private static final String TASK = 'compileJava'
    private static final String KEY = 'MAIN/PRODUCTION/' + TASK

    def 'same compiler invocation retains the calls of both top level types'() {
        given:
        def source = directory.resolve('Types.java')
        Files.writeString(source, 'class First { int x = Integer.parseInt("1"); } class Second { long y = Long.parseLong("2"); }')
        def manifest = bindCompiler()
        def fragment = directory.resolve("build-guards/fragments/${KEY}/javac.json")
        def arguments = ["-Xplugin:${GuardCompilerPlugin.NAME} ${directory.toUri()} ${fragment.toUri()} ${MODULE}:${TASK}".toString(),
                         '-proc:none', '-d', directory.toString()]
        def compiler = ToolProvider.systemJavaCompiler

        when:
        compiler.getStandardFileManager(null, null, null).withCloseable { manager ->
            assert compiler.getTask(null, manager, null, arguments, null, manager.getJavaFileObjects(source.toFile())).call()
        }
        def observation = adapter().read(directory, directory, manifest, new Partition(InputKind.JAVA_SOURCE, KEY), null, Set.of('Types.java'))
        def facts = observation.context().model().view(CompilerFacts)

        then:
        verifyAll {
            observation.targets() == Set.of('Types.java')
            facts.calls().findAll { it.member().startsWith('parse') }*.owner().sort() == ['java.lang.Integer', 'java.lang.Long']
        }
    }

    def 'a compiler fragment from another task cannot contribute a source partition'() {
        given:
        def manifest = bindCompiler()
        GuardReportJson.write(directory.resolve("build-guards/fragments/${KEY}/javac.json"),
            [schema: CompilerFacts.JAVA.schemaId(), task: ':other:compileJava', sources: [:]])

        when:
        adapter().read(directory, directory, manifest, new Partition(InputKind.JAVA_SOURCE, KEY), null, Set.of('Types.java'))

        then:
        def failure = thrown(IllegalStateException)
        failure.message.contains(':sample:compileJava')
    }

    private ModuleRuleBindings.Manifest bindCompiler() {
        def scope = [input: InputKind.JAVA_SOURCE, sourceSet: SourceSetRole.MAIN, origin: Origin.PRODUCTION, task: TASK]
        GuardReportJson.write(directory.resolve('config/build-guards/module.json'), [schemaVersion: 1, module: MODULE,
            moduleRole: 'JAVA_LIBRARY', partitions: [scope], enabledRules: [], taskRoles: [(TASK): 'COMPILE'],
            factBindings: [(CompilerFacts.JAVA.producerId()): [scope + [schemaId: CompilerFacts.JAVA.schemaId(), task: TASK]]]])
        ModuleRuleBindings.Manifest.read(directory, MODULE)
    }

    private static ModuleGuardHost.InputAdapter adapter() {
        ServiceLoader.load(ModuleGuardHost.InputAdapter, GuardCompilerPluginIntegrationSpec.classLoader)
            .find { it.input() == InputKind.JAVA_SOURCE }
    }
}
