package org.libprunus.buildguard.wiring

import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testfixtures.internal.ProjectBuilderImpl
import org.libprunus.buildguard.javasource.GuardCompilerPlugin
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.source.CompilerFacts
import spock.lang.Specification
import spock.lang.TempDir

class JavaCompilerInputAdapterSpec extends Specification {
    @TempDir File root

    private static final String KEY = 'TEST/TEST/compileTestJava'

    def project

    def setup() {
        project = ProjectBuilder.builder().withProjectDir(root).build()
        project.pluginManager.apply('java')
    }

    def cleanup() {
        // ProjectBuilder exposes no public teardown for the project's services.
        ProjectBuilderImpl.stop(project)
    }

    def 'installing hooks the bound Java compilation and wires its fragment and sources into settlement'() {
        given:
        bind('JAVA_SOURCE')
        write('src/test/java/sample/Sample.java', 'package sample; class Sample {}')
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)

        when:
        JavaCompilerInputAdapter.install(project, manifest(), host)
        def compile = project.tasks.getByName('compileTestJava')
        def settle = host.get()
        def fragment = project.layout.buildDirectory.file("build-guards/fragments/${KEY}/javac.json").get().asFile

        then:
        verifyAll {
            !compile.options.incremental
            compile.options.compilerArgs.any { it.startsWith("-Xplugin:${GuardCompilerPlugin.NAME} ") && it.endsWith(' :compileTestJava') && it.contains(fragment.toURI().toASCIIString()) }
            compile.options.annotationProcessorPath.files.contains(new File(GuardCompilerPlugin.protectionDomain.codeSource.location.toURI()))
            compile.outputs.files.files.contains(fragment)
            settle.compilerSources.get().keySet() == [KEY] as Set
            settle.compilerSources.get()[KEY].files.files*.name == ['Sample.java']
            settle.taskDependencies.getDependencies(settle).contains(compile)
            settle.inputs.files.files.contains(fragment)
            settle.groovySources.get().isEmpty()
        }
    }

    def 'a processor path already in use keeps its entries beside the guard plugin'() {
        given:
        bind('JAVA_SOURCE')
        def existing = new File(root, 'processor.jar')
        project.tasks.named('compileTestJava') { it.options.annotationProcessorPath = project.files(existing) }
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)

        when:
        JavaCompilerInputAdapter.install(project, manifest(), host)
        def path = project.tasks.getByName('compileTestJava').options.annotationProcessorPath.files

        then:
        path.containsAll([existing, new File(GuardCompilerPlugin.protectionDomain.codeSource.location.toURI())])
    }

    def 'a Java binding that is not a Java source input is refused'() {
        given:
        bind('TEXT_BUILD')
        def host = project.tasks.register('settleBuildGuardRules', ModuleGuardHost)

        when:
        JavaCompilerInputAdapter.install(project, manifest(), host)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid Java compiler input binding'
    }

    private void bind(String input) {
        def scope = [input: input, sourceSet: 'TEST', origin: 'TEST', task: 'compileTestJava']
        GuardReportJson.write(root.toPath().resolve('config/build-guards/module.json'), [schemaVersion: 1, module: ':',
            moduleRole: 'JAVA_LIBRARY', partitions: [scope], enabledRules: [], taskRoles: [compileTestJava: 'COMPILE'],
            factBindings: [(CompilerFacts.JAVA.producerId()): [scope + [task: 'compileTestJava', schemaId: CompilerFacts.JAVA.schemaId()]]]])
    }

    private ModuleRuleBindings.Manifest manifest() {
        ModuleRuleBindings.Manifest.read(root.toPath(), ':')
    }

    private void write(String name, String text) {
        def file = new File(root, name)
        file.parentFile.mkdirs()
        file.text = text
    }
}
