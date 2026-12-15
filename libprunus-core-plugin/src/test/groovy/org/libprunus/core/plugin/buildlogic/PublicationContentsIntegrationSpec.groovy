package org.libprunus.core.plugin.buildlogic

import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.GradleRunner
import org.libprunus.buildguard.report.GuardReportJson
import org.libprunus.buildguard.report.PublicationSettlement
import org.libprunus.buildguard.wiring.CheckPublicationContents
import spock.lang.Specification
import spock.lang.TempDir

class PublicationContentsIntegrationSpec extends Specification {
    @TempDir Path project
    private static final String RELEASE_RULE = 'release-artifact-data'

    def 'a published resource may reference a production object and rejects an object defined only by a fixture'() {
        given:
        setupPublication([RELEASE_RULE], ['seeds/types.properties'])
        write('seeds/types.properties', 'seed.binding=enabled')
        write('src/main/resources/types.properties', 'production.binding=enabled')
        write('src/test/resources/types.properties', 'fixture.binding=enabled')
        write('src/test/java/sample/FixtureType.java', 'package sample; public class FixtureType {}')
        write('src/main/resources/selection.txt', selected)

        when:
        def runner = publication()
        def result = accepted ? runner.build() : runner.buildAndFail()

        then:
        verifyAll {
            Files.exists(project.resolve('repository/sample/ledger/1/ledger-1.jar')) == accepted
            Files.exists(project.resolve('build/' + CheckPublicationContents.RECEIPT)) == accepted
            result.output.contains('development-only object') == !accepted
        }

        where:
        selected             || accepted
        'production.binding' || true
        'fixture.binding'    || false
        'seed.binding'       || false
        'sample.FixtureType' || false
    }

    private enum ReferenceSite { TEST, MEMBER, SERVICE, IMPORT }

    def 'publication permits test consumers and identifies production references to the selected fixture variant at their use site'() {
        given:
        setupPublication([PublicationSettlement.FIXTURE_RULE])
        Files.writeString(project.resolve('settings.gradle'), "\ninclude 'provider'", java.nio.file.StandardOpenOption.APPEND)
        write('provider/build.gradle', "plugins { id 'java-test-fixtures' }; group = 'sample'; version = '1'")
        write('provider/src/testFixtures/java/sample/Fixture.java',
            'package sample; public class Fixture implements Runnable { public void run() {} public static int value() { return 1; } }')
        String scope = site == ReferenceSite.TEST ? 'testImplementation' : 'implementation'
        Files.writeString(project.resolve('build.gradle'), "\ndependencies { ${scope}(testFixtures(project(':provider'))) }", java.nio.file.StandardOpenOption.APPEND)
        write('src/main/java/sample/Entry.java', 'package sample; public class Entry {}')
        def consumer = 'package sample; public class Consumer { public int value() { return Fixture.value(); } }'
        switch (site) {
            case ReferenceSite.TEST -> write('src/test/java/sample/Consumer.java', consumer)
            case ReferenceSite.MEMBER -> write('src/main/java/sample/Consumer.java', consumer)
            case ReferenceSite.SERVICE -> write('src/main/resources/META-INF/services/java.lang.Runnable', '# providers\nsample.Fixture')
            case ReferenceSite.IMPORT -> write('src/main/resources/META-INF/spring/sample.imports', '# imports\nsample.Fixture')
        }

        when:
        def runner = publication()
        def result = site == ReferenceSite.TEST ? runner.build() : runner.buildAndFail()

        then:
        verifyAll {
            Files.exists(project.resolve('repository/sample/ledger/1/ledger-1.jar')) == (site == ReferenceSite.TEST)
            Files.exists(project.resolve('build/' + CheckPublicationContents.RECEIPT)) == (site == ReferenceSite.TEST)
            if (location) {
                assert result.output.contains(location)
                assert result.output.contains('Production reference to a fixture declaration: sample.Fixture')
            }
        }

        where:
        site                 || location
        ReferenceSite.TEST   || null
        ReferenceSite.MEMBER || 'sample.Consumer#value()I'
        ReferenceSite.SERVICE || 'META-INF/services/java.lang.Runnable:2'
        ReferenceSite.IMPORT || 'META-INF/spring/sample.imports:2'
    }

    private void setupPublication(List<String> rules, List<String> seeds = []) {
        write('settings.gradle', "rootProject.name = 'ledger'")
        write('build.gradle', '''
            plugins {
                id 'java-library'
                id 'maven-publish'
                id 'org.libprunus.libprunus-core-plugin' apply false
            }
            group = 'sample'
            version = '1'
            publishing {
                publications { library(MavenPublication) { from components.java } }
                repositories { maven { url = layout.projectDirectory.dir('repository') } }
            }
            afterEvaluate { org.libprunus.buildguard.wiring.ModuleGuardHost.install(project, { true }) }
        ''')
        def facts = [
            'archive-index': ['ARCHIVE', 'final-publication-entries/v1'],
            'publication-provenance': ['TEXT_BUILD', 'object-definitions/v1']
        ]
        if (rules.contains(PublicationSettlement.FIXTURE_RULE)) facts['class-index'] = ['CLASS_FILES', 'resolved-class-references/v1']
        def partitions = facts.values().collect { [input: it[0], sourceSet: 'MAIN', origin: 'PRODUCTION', task: CheckPublicationContents.TASK] }
        GuardReportJson.write(project.resolve('config/build-guards/module.json'), [
            schemaVersion: 1, module: ':', moduleRole: 'JAVA_LIBRARY', enabledRules: rules,
            partitions: partitions, taskRoles: [(CheckPublicationContents.TASK): 'GUARD_INPUT',
                jar: 'PACKAGE', generatePomFileForLibraryPublication: 'PUBLICATION'],
            factBindings: facts.collectEntries { name, row ->
                [(name): [[input: row[0], sourceSet: 'MAIN', origin: 'PRODUCTION', task: CheckPublicationContents.TASK, schemaId: row[1]]]]
            }, tableBindings: [RULE_DATA: [kind: 'RULE_DATA', schemaVersion: 1, inline: [seedSources: seeds]]]])
    }

    private GradleRunner publication() {
        GradleRunner.create().withPluginClasspath().withDebug(true)
                .withProjectDir(project.toFile()).withArguments('testClasses', 'publish', '--offline', '--console=plain')
    }

    private void write(String name, String value) {
        def path = project.resolve(name)
        Files.createDirectories(path.parent)
        Files.writeString(path, value)
    }
}
