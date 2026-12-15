package org.libprunus.buildguard.rule.surface

import org.libprunus.buildguard.rule.surface.fixture.GuardSettlement
import org.libprunus.buildguard.source.ArchiveSurface
import org.libprunus.buildguard.source.ArchiveSurface.Channel
import org.libprunus.buildguard.source.DevelopmentObjects
import org.libprunus.buildguard.source.Origin
import org.libprunus.buildguard.source.ResolvedComponent
import org.libprunus.buildguard.source.ResolvedReferences
import org.libprunus.buildguard.source.SourceSetRole
import org.libprunus.buildguard.source.Symbol
import org.libprunus.buildguard.source.SymbolKind
import spock.lang.Specification

class PublicationSourcesIntegrationSpec extends Specification {
    private static final ResolvedComponent COMPONENT = new ResolvedComponent.Project(':', ':sample')
    private static final ResolvedReferences.Variant MAIN = new ResolvedReferences.Variant(COMPONENT, 'main', SourceSetRole.MAIN)
    private static final ResolvedReferences.Variant FIXTURE = new ResolvedReferences.Variant(COMPONENT, 'examples', SourceSetRole.TEST_FIXTURES)
    private static final Symbol RESOURCE = new Symbol(SymbolKind.ARCHIVE_ENTRY, 'sample.jar!/data')
    private static final Symbol TYPE = new Symbol(SymbolKind.TYPE, 'sample.Entry')
    private static final Symbol MEMBER = new Symbol(SymbolKind.MEMBER, 'sample.Use#load()V')

    def 'production entries accept shared definitions and identify only development sources or exclusively development definitions'() {
        given:
        def entry = ArchiveSurface.Entry.builder().variant(MAIN).path('data').channel(Channel.RESOURCE).sources(Set.of(source))
            .objectReferences(Set.of('key')).build()
        def surface = new ArchiveSurface(Set.of(RESOURCE), [(RESOURCE): entry], [:])
        def objects = new DevelopmentObjects([application: Origin.PRODUCTION, examples: Origin.FIXTURE, seed: Origin.PRODUCTION],
            [key: definitions.toSet()])

        when:
        def findings = GuardSettlement.findings('release-artifact-data', [(ArchiveSurface.FACT): surface,
            (DevelopmentObjects.FACT): objects], [seedSources: ['seed']])

        then:
        verifyAll {
            findings*.symbol() == expected.collect { RESOURCE }
            findings*.occurrenceKind()*.value() == expected
        }

        where:
        source        | definitions                 || expected
        'application' | ['examples', 'application'] || []
        'examples'    | ['application']             || ['development-source']
        'application' | ['examples', 'seed']        || ['development-object']
        'seed'        | ['application']             || ['development-source']
    }

    def 'a fixtures jar entry from a fixture source is accepted beside a clean main entry'() {
        given:
        def fixtureSymbol = new Symbol(SymbolKind.ARCHIVE_ENTRY, 'sample-test-fixtures.jar!/sample/Peer.class')
        def mainEntry = ArchiveSurface.Entry.builder().variant(MAIN).path('data').channel(Channel.RESOURCE)
            .sources(Set.of('application')).objectReferences(Set.of()).build()
        def fixtureEntry = ArchiveSurface.Entry.builder().variant(FIXTURE).path('sample/Peer.class').channel(Channel.CLASS)
            .sources(Set.of('examples')).objectReferences(Set.of()).build()
        def surface = new ArchiveSurface(Set.of(RESOURCE, fixtureSymbol), [(RESOURCE): mainEntry, (fixtureSymbol): fixtureEntry], [:])
        def objects = new DevelopmentObjects([application: Origin.PRODUCTION, examples: Origin.FIXTURE], [:])

        when:
        def findings = GuardSettlement.findings('release-artifact-data', [(ArchiveSurface.FACT): surface,
            (DevelopmentObjects.FACT): objects], [seedSources: []])

        then:
        findings.isEmpty()
    }

    def 'a main jar entry from a fixture source is rejected even when a fixtures jar entry shares the surface'() {
        given:
        def fixtureSymbol = new Symbol(SymbolKind.ARCHIVE_ENTRY, 'sample-test-fixtures.jar!/sample/Peer.class')
        def mainEntry = ArchiveSurface.Entry.builder().variant(MAIN).path('data').channel(Channel.RESOURCE)
            .sources(Set.of('examples')).objectReferences(Set.of()).build()
        def fixtureEntry = ArchiveSurface.Entry.builder().variant(FIXTURE).path('sample/Peer.class').channel(Channel.CLASS)
            .sources(Set.of('examples')).objectReferences(Set.of()).build()
        def surface = new ArchiveSurface(Set.of(RESOURCE, fixtureSymbol), [(RESOURCE): mainEntry, (fixtureSymbol): fixtureEntry], [:])
        def objects = new DevelopmentObjects([examples: Origin.FIXTURE], [:])

        when:
        def findings = GuardSettlement.findings('release-artifact-data', [(ArchiveSurface.FACT): surface,
            (DevelopmentObjects.FACT): objects], [seedSources: []])

        then:
        verifyAll {
            findings*.symbol() == [RESOURCE]
            findings*.occurrenceKind()*.value() == ['development-source']
        }
    }

    def 'fixture checking uses the selected variant for compiled members and each final descriptor line'() {
        given:
        def target = new ResolvedReferences.Target(targetVariant, TYPE, TYPE)
        def descriptor = channel != Channel.CLASS
        def entryPath = channel == Channel.SERVICE ? 'META-INF/services/sample.Service' : 'META-INF/spring/sample.imports'
        def site = new Symbol(SymbolKind.ARCHIVE_ENTRY, descriptor ? entryPath : 'sample/Use.class')
        def edge = new ResolvedReferences.Edge(sourceVariant, MEMBER, target)
        def entry = ArchiveSurface.Entry.builder().variant(MAIN).path(site.canonicalKey()).channel(channel).sources(Set.of('application'))
            .objectReferences(Set.of()).classReferences(!descriptor && sourceVariant == MAIN ? [edge] : [])
            .descriptorLines(descriptor ? ['# providers', ' sample.Entry  # selected'] : []).build()
        def service = new Symbol(SymbolKind.TYPE, 'sample.Service')
        def surface = new ArchiveSurface(Set.of(site), [(site): entry], [(MAIN): ['sample.Entry': target,
            'sample.Service': new ResolvedReferences.Target(MAIN, service, service)]])

        when:
        def findings = GuardSettlement.findings('production-fixture-references', [(ArchiveSurface.FACT): surface,
            (ResolvedReferences.CLASSES): new ResolvedReferences(descriptor ? [] : [edge])], [:])

        then:
        findings*.symbol()*.canonicalKey() == expected

        where:
        channel               | sourceVariant | targetVariant || expected
        Channel.CLASS         | FIXTURE       | FIXTURE       || []
        Channel.CLASS         | MAIN          | FIXTURE       || [MEMBER.canonicalKey()]
        Channel.SERVICE       | MAIN          | MAIN          || []
        Channel.SERVICE       | MAIN          | FIXTURE       || ['META-INF/services/sample.Service:2']
        Channel.SPRING_IMPORTS| MAIN          | MAIN          || []
        Channel.SPRING_IMPORTS| MAIN          | FIXTURE       || ['META-INF/spring/sample.imports:2']
    }

    def 'an equally sized publication index containing a substitute artifact cannot settle a release'() {
        given:
        def missing = new Symbol(SymbolKind.ARCHIVE_ENTRY, 'sample.jar!/absent')
        def entry = ArchiveSurface.Entry.builder().variant(MAIN).path('data').channel(Channel.RESOURCE).sources(Set.of('application'))
            .objectReferences(Set.of()).build()
        def surface = new ArchiveSurface(Set.of(missing), [(RESOURCE): entry], [:])

        when:
        GuardSettlement.findings('release-artifact-data', [(ArchiveSurface.FACT): surface,
            (DevelopmentObjects.FACT): new DevelopmentObjects([:], [:])], [seedSources: []])

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'Incomplete publication inventory'
    }
}
