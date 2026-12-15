package org.libprunus.document

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

@Timeout(value = 2, unit = TimeUnit.MINUTES)
class DocumentPublicationIntegrationSpec extends Specification {
    private enum Descriptor { MODULE, POM }
    private enum Component { FORMAT, RENDERING }
    private enum Launch { CLASSPATH, MODULE_PATH }
    private static final String MODULE = 'libprunus-document'

    @TempDir Path directory

    def 'compiles and runs the published #component consumer from the #descriptor descriptor'() {
        given:
        def runner = consumer(descriptor, component, candidateRepository())

        when:
        def result = runner.withArguments(['run'] + runner.arguments).build()

        then:
        verifyAll {
            result.task(':verifyConsumerDependencies').outcome == TaskOutcome.SUCCESS
            result.task(':run').outcome == TaskOutcome.SUCCESS
        }

        where:
        [descriptor, component] << [Descriptor.values().toList(), Component.values().toList()].combinations()
    }

    def 'runs the published format consumer with Document resolved as a named module'() {
        given:
        def runner = consumer(Descriptor.MODULE, Component.FORMAT, candidateRepository(), Launch.MODULE_PATH)

        when:
        def result = runner.withArguments(['run'] + runner.arguments).build()

        then:
        verifyAll {
            result.task(':verifyConsumerDependencies').outcome == TaskOutcome.SUCCESS
            result.task(':run').outcome == TaskOutcome.SUCCESS
            result.output.readLines().any { line ->
                line.startsWith('org.libprunus.document.consumer requires org.libprunus.document ')
            }
        }
    }

    def 'refuses to compile a named consumer that references a non-exported Document package'() {
        given:
        def runner = consumer(Descriptor.MODULE, Component.FORMAT, candidateRepository(), Launch.MODULE_PATH)
        def source = runner.projectDir.toPath().resolve('src/format/java/consumer/DocumentInternals.java')
        def internalPackage = 'org.libprunus.document.text.visible'
        Files.writeString(source, """
            package consumer;

            record DocumentInternals(${internalPackage}.VisibleText text) {}
            """.stripIndent())

        when:
        def result = runner.withArguments(['compileJava'] + runner.arguments).buildAndFail()

        then:
        verifyAll {
            result.task(':compileJava')?.outcome == TaskOutcome.FAILED
            result.output.readLines().any { line ->
                line.contains("${source.fileName}:") &&
                    line.contains("compiler.err.package.not.visible: $internalPackage, " +
                        "(compiler.misc.not.def.access.not.exported: $internalPackage, org.libprunus.document)")
            }
            result.task(':run') == null
        }
    }

    def 'refuses the #descriptor publication when the format API exposes its Markdown parser'() {
        given:
        def repository = directory.resolve('invalid-publication')
        copyTree(candidateRepository(), repository)
        exposeParser(repository, descriptor)
        def runner = consumer(descriptor, Component.FORMAT, repository)

        when:
        def result = runner.withArguments(['run'] + runner.arguments).buildAndFail()

        then:
        verifyAll {
            result.task(':verifyConsumerDependencies').outcome == TaskOutcome.FAILED
            result.output.contains('Document compile classpath exposes')
            result.output.contains('commonmark')
            result.task(':run') == null
        }

        where:
        descriptor << Descriptor.values()
    }

    private static void exposeParser(Path repository, Descriptor descriptor) {
        def release = System.getProperty('candidateVersion')
        def base = repository.resolve("org/libprunus/$MODULE/$release/$MODULE-$release")
        switch (descriptor) {
            case Descriptor.MODULE -> exposeModuleParser(Path.of(base.toString() + '.module').toFile())
            case Descriptor.POM -> exposePomParser(Path.of(base.toString() + '.pom').toFile())
        }
    }

    private static void exposeModuleParser(File file) {
        def metadata = new JsonSlurper().parse(file)
        def parser = metadata.variants.find { it.name == 'runtimeElements' }.dependencies.find {
            it.group == 'org.commonmark' && it.module == 'commonmark'
        }
        assert parser != null
        metadata.variants.find { it.name == 'apiElements' }.dependencies.add(parser)
        file.setText(JsonOutput.toJson(metadata), 'UTF-8')
    }

    private static void exposePomParser(File file) {
        def pom = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().parse(file)
        def deps = pom.getElementsByTagName('dependency')
        def parser = (0..<deps.length).collect { deps.item(it) }.find {
            it.getElementsByTagName('artifactId').item(0).textContent == 'commonmark'
        }
        assert parser.getElementsByTagName('scope').item(0).textContent == 'runtime'
        parser.getElementsByTagName('scope').item(0).textContent = 'compile'
        TransformerFactory.newDefaultInstance().newTransformer().transform(new DOMSource(pom), new StreamResult(file))
    }

    private GradleRunner consumer(
        Descriptor descriptor, Component component, Path repository, Launch launch = Launch.CLASSPATH) {
        def project = directory.resolve('consumer')
        copyTree(Path.of('src/test/consumer'), project)
        GradleRunner.create().withProjectDir(project.toFile()).withDebug(true).withArguments(
            '--console=plain', "-Pcomponent=$component", "-Pdescriptor=$descriptor", "-Plaunch=$launch",
            "-PcommonmarkVersion=${System.getProperty('commonmarkVersion')}", "-PpoiVersion=${System.getProperty('poiVersion')}",
            "-Pmime4jVersion=${System.getProperty('mime4jVersion')}",
            "-PcandidateVersion=${System.getProperty('candidateVersion')}", "-PcandidateRepository=${repository.toUri()}")
    }

    private static Path candidateRepository() {
        Path.of(URI.create(System.getProperty('candidateRepository')))
    }

    private static void copyTree(Path source, Path destination) {
        Files.walk(source).withCloseable { paths ->
            paths.forEach { path ->
                def target = destination.resolve(source.relativize(path))
                if (Files.isDirectory(path)) Files.createDirectories(target)
                else Files.copy(path, target)
            }
        }
    }
}
