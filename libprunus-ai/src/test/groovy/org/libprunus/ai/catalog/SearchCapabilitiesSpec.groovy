package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class SearchCapabilitiesSpec extends Specification {
    def "removes same-mode subdomains while preserving independent mode coverage"() {
        given:
        def supplied = [
            (SearchMode.NETWORK): named('sails.example.org', 'red.kites.example.org', 'kites.example.org', 'notkites.example.org'),
            (SearchMode.OFFLINE): named('red.kites.example.org', 'archive.example.org')
        ]

        when:
        def capabilities = SearchCapabilities.builder().domains(supplied).build()
        supplied.clear()

        then:
        verifyAll {
            capabilities.domains() == [
                (SearchMode.NETWORK): named('kites.example.org', 'notkites.example.org', 'sails.example.org'),
                (SearchMode.OFFLINE): named('archive.example.org', 'red.kites.example.org')
            ]
            !capabilities.domains().containsKey(SearchMode.OFF)
        }
    }

    def "catalog registration collapses duplicate names before pruning covered children"() {
        given:
        def parent = new DomainName('kites.example.org')
        def child = new DomainName('red.kites.example.org')
        def sibling = new DomainName('archive.example.org')
        def supplied = [child, parent, new DomainName(parent.ascii()), sibling]

        when:
        def capabilities = SearchCapabilities.builder(withItems(supplied.size()))
            .namedDomains(SearchMode.NETWORK, supplied).build()
        supplied.clear()

        then:
        capabilities.domains() == [(SearchMode.NETWORK): new SearchDomains.Named([sibling, parent])]
    }

    def "catalog counts the raw named domain list before collapsing duplicates"() {
        given:
        def domains = Collections.nCopies(3, new DomainName('kites.example.org'))
        def builder = SearchCapabilities.builder(withItems(2))
        def log = new RefusalLogCapture()

        when:
        builder.namedDomains(SearchMode.NETWORK, domains).build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'search domains')

        cleanup:
        log?.close()
    }

    def "leaves force search disabled when the builder does not declare it"() {
        given:
        def coverage = [(SearchMode.NETWORK): new SearchDomains.All()]

        when:
        def capabilities = SearchCapabilities.builder().domains(coverage).build()

        then:
        verifyAll {
            capabilities.domains() == coverage
            !capabilities.canForceSearch()
        }
    }

    def "retains an explicitly supplied force-search capability with #mode coverage"() {
        given:
        def coverage = [(mode): new SearchDomains.All()]

        when:
        def capabilities = SearchCapabilities.builder().domains(coverage).canForceSearch(true).build()

        then:
        verifyAll {
            capabilities.domains() == coverage
            capabilities.canForceSearch()
        }

        where:
        mode << [SearchMode.NETWORK, SearchMode.OFFLINE]
    }

    def "retains the #cap named domains at the capability item limit"() {
        given:
        def bounds = withItems(cap)
        def names = (0..<cap).collect { new DomainName('domain-' + it + '.example.org') }

        when:
        def supplied = construction.invoke({ new SearchDomains.Named(names) }, { new SearchDomains.Named(names, bounds) })
        def builder = construction.invoke({ SearchCapabilities.builder() }, { SearchCapabilities.builder(bounds) })
        def capabilities = builder.domains([(SearchMode.OFFLINE): supplied]).build()

        then:
        def retained = capabilities.domains()[SearchMode.OFFLINE].domains()
        retained.size() == cap
        retained.toSet() == names.toSet()

        where:
        [construction, cap] << [[ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "allows offline-only coverage when force search is disabled"() {
        given:
        def coverage = [(SearchMode.OFFLINE): new SearchDomains.All()]

        when:
        def capabilities = SearchCapabilities.builder().domains(coverage).canForceSearch(false).build()

        then:
        verifyAll {
            capabilities.domains() == coverage
            !capabilities.canForceSearch()
        }
    }

    def "rejects OFF as a search coverage key"() {
        given:
        def coverage = [(SearchMode.OFF): new SearchDomains.All()]

        def log = new RefusalLogCapture(RuleRefusal)

        when:
        SearchCapabilities.builder().domains(coverage).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Search domain coverage requires an active mode'
        coverage.keySet() == Set.of(SearchMode.OFF)
        log.assertRefusal(RefusalRule.ACTIVE_MODE.label(), 'search mode')

        cleanup:
        log?.close()
    }

    def "rejects forced search if no active coverage is declared"() {
        given:
        def builder = SearchCapabilities.builder().domains([:]).canForceSearch(true)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Forced search requires active domain coverage'
    }

    def "empty coverage is valid when the caller does not enable forced search"() {
        when:
        def capabilities = SearchCapabilities.builder().domains([:]).build()

        then:
        capabilities.domains().isEmpty()
        !capabilities.canForceSearch()
    }

    def "building search capabilities retains forced search support"() {
        given:
        def builder = SearchCapabilities.builder().domains([(SearchMode.NETWORK): new SearchDomains.All()]).canForceSearch(true)

        when:
        def first = builder.build()

        then:
        first.canForceSearch()
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(SearchCapabilities.builder().domains([(SearchMode.NETWORK): new SearchDomains.All()]).canForceSearch(true))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static SearchDomains.Named named(String... names) {
        new SearchDomains.Named(names.collect { new DomainName(it) })
    }

    def "the selected item cap applies to rebuilt domain coverage"() {
        given:
        def bounds = withItems(2)
        def supplied = named('third.example.org', 'first.example.org', 'second.example.org')
        def builder = SearchCapabilities.builder(bounds).domains([(SearchMode.NETWORK): supplied])

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
    }
}
