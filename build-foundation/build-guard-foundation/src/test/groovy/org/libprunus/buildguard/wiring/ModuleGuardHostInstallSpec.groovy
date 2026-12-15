package org.libprunus.buildguard.wiring

import java.nio.file.Files
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testfixtures.internal.ProjectBuilderImpl
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.table.ModuleTableBindings
import spock.lang.Specification
import spock.lang.TempDir

class ModuleGuardHostInstallSpec extends Specification {

    @TempDir File root

    def project

    def setup() {
        project = ProjectBuilder.builder().withProjectDir(root).build()
        project.pluginManager.apply('java')
    }

    def cleanup() {
        // ProjectBuilder exposes no public teardown for the project's services.
        ProjectBuilderImpl.stop(project)
    }

    def "A module without a declaration file installs nothing"() {
        when:
        ModuleGuardHost.install(project, { true })

        then:
        verifyAll {
            !project.tasks.names.contains('settleBuildGuardRules')
            !project.tasks.names.contains('verifyBuildGuards')
            project.configurations.findByName('buildGuardRules') == null
        }
    }

    def "A declaration whose rules are all refused installs nothing"() {
        given:
        declare(['production-static-state'])

        when:
        ModuleGuardHost.install(project, { false })

        then:
        verifyAll {
            !project.tasks.names.contains('settleBuildGuardRules')
            !project.tasks.names.contains('verifyBuildGuards')
            project.configurations.findByName('buildGuardRules') == null
        }
    }

    def "Only the permitted rules reach the settlement task"() {
        given:
        declare(['production-static-state', 'array-signature-boundary'])

        when:
        ModuleGuardHost.install(project, { id -> id == 'array-signature-boundary' })

        then:
        project.tasks.named('settleBuildGuardRules', ModuleGuardHost).get().enabledRules.get() == ['array-signature-boundary']
    }

    def "An enabled selection registers a resolvable rule classpath and a settlement task reached by check"() {
        given:
        declare(['production-static-state'])

        when:
        ModuleGuardHost.install(project, { true })
        def settle = project.tasks.named('settleBuildGuardRules', ModuleGuardHost).get()
        def verify = project.tasks.named('verifyBuildGuards').get()
        def check = project.tasks.named('check').get()
        def rules = project.configurations.getByName('buildGuardRules')

        then:
        verifyAll {
            settle.group == 'verification'
            settle.enabledRules.get() == ['production-static-state']
            settle.moduleKey.get() == ':'
            settle.moduleDirectory.get().asFile == root
            settle.moduleBuildDirectory.get().asFile == new File(root, 'build')
            settle.dispatchReport.get().asFile == new File(root, 'build/build-guards/settlement/module.json')
            settle.ruleClasspath.from.contains(rules)
            verify.group == 'verification'
            verify.taskDependencies.getDependencies(verify)*.name == ['settleBuildGuardRules']
            check.taskDependencies.getDependencies(check).contains(verify)
            !rules.canBeConsumed
            rules.canBeResolved
        }
    }

    def "A settlement run discards the previous dispatch report and refuses a selection without its table"() {
        given:
        declare(['production-static-state'])
        ModuleGuardHost.install(project, { true })
        def settle = project.tasks.named('settleBuildGuardRules', ModuleGuardHost).get()
        def report = settle.dispatchReport.get().asFile.toPath()
        Files.createDirectories(report.parent)
        Files.writeString(report, '{}')

        when:
        settle.verify()

        then:
        def failure = thrown(IllegalStateException)
        failure.message.startsWith('Missing required table ')
        Files.notExists(report)
    }

    def "Compiler inputs are installed for the compilations a rule reads and left alone for a rule that reads none"() {
        given:
        project.pluginManager.apply('groovy')
        declareCompilers(rules)

        when:
        ModuleGuardHost.install(project, { true })
        def settle = project.tasks.named('settleBuildGuardRules', ModuleGuardHost).get()

        then:
        verifyAll {
            settle.compilerSources.get().keySet() == javaPartitions as Set
            settle.groovySources.get().keySet() == groovyPartitions as Set
            project.tasks.names.contains('writeGuardCompilerScriptCompileTestGroovy') == !groovyPartitions.isEmpty()
        }

        where:
        rules                       || javaPartitions               | groovyPartitions
        ['closed-branch']           || ['TEST/TEST/compileTestJava'] | ['TEST/TEST/compileTestGroovy']
        ['production-static-state'] || []                            | []
    }

    private void declareCompilers(List<String> rules) {
        def java = [input: 'JAVA_SOURCE', sourceSet: 'TEST', origin: 'TEST', task: 'compileTestJava']
        def groovy = [input: 'TEXT_BUILD', sourceSet: 'TEST', origin: 'TEST', task: 'compileTestGroovy']
        GuardReportJson.write(root.toPath().resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':', moduleRole: 'JAVA_LIBRARY', enabledRules: rules, partitions: [java, groovy],
            taskRoles: [compileTestJava: 'COMPILE', compileTestGroovy: 'GROOVY_COMPILE'],
            factBindings: ['javac-symbols': [java + [task: 'compileTestJava', schemaId: 'compiler-facts/v1']],
                           'groovy-symbols': [groovy + [task: 'compileTestGroovy', schemaId: 'compiler-facts/v1']]]])
    }

    private void declare(List<String> rules) {
        GuardReportJson.write(root.toPath().resolve(ModuleTableBindings.MODULE_FILE), [
            schemaVersion: 1, module: ':', moduleRole: 'JAVA_LIBRARY', enabledRules: rules, partitions: [],
            taskRoles: [:]])
    }
}
