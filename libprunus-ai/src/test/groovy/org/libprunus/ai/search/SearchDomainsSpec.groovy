package org.libprunus.ai.search

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.request.fixture.RequestTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class SearchDomainsSpec extends Specification {

    private static final String FIRST_DOMAIN = 'zinnia.example.org'
    private static final String SECOND_DOMAIN = 'aster.example.org'

    def "all-domain selections have no distinguishing state and compare unequal to a named selection"() {
        given:
        def all = new SearchDomains.All()
        def anotherAll = new SearchDomains.All()
        def named = new SearchDomains.Named([new DomainName(FIRST_DOMAIN)])

        when:
        boolean equalToAll = all.equals(anotherAll)
        boolean equalToNamed = all.equals(named)

        then:
        verifyAll {
            equalToAll
            !equalToNamed
        }
    }

    def "constructing named search domains retains #spellings in order after the caller clears its list"() {
        given:
        List<DomainName> callerDomains = spellings.collect { new DomainName(it) }
        List<DomainName> expected = new ArrayList<>(callerDomains)

        when:
        def named = new SearchDomains.Named(callerDomains)
        callerDomains.clear()
        def retained = named.domains()

        then:
        !retained.isEmpty()
        retained.size() == expected.size()
        retained == expected

        where:
        spellings << [[FIRST_DOMAIN], [FIRST_DOMAIN, SECOND_DOMAIN]]
    }

    def "owns distinct named search domains in order at the item limit"() {
        given:
        def bounds = withItems(cap)
        def names = ((cap - 1)..0).collect { new DomainName('kite-' + it + '.example.org') }
        def expected = List.copyOf(names)

        when:
        def selection = construction.invoke({ new SearchDomains.Named(names) }, { new SearchDomains.Named(names, bounds) })
        names.clear()

        then:
        selection.domains().size() == cap
        selection.domains() == expected


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]]
    }

    def "rejects a domain list longer than the item limit before traversal"() {
        given:
        def bounds = withItems(cap)
        def names = unreadableList(cap + 1)

        when:
        construction.invoke({ new SearchDomains.Named(names) }, { new SearchDomains.Named(names, bounds) })

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Collection exceeds the construction item limit'


        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, MAXIMUM_ITEMS + 1]]
    }

    def "constructing named search domains refuses a null list"() {
        given:
        List<DomainName> missingDomains = null
        def log = new RefusalLogCapture()

        when:
        new SearchDomains.Named(missingDomains)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Search domains are required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'search domains')

        cleanup:
        log?.close()
    }

    def "constructing named search domains refuses an empty list without changing it"() {
        given:
        List<DomainName> callerDomains = []

        when:
        new SearchDomains.Named(callerDomains)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'At least one search domain is required'
        verifyAll {
            callerDomains.isEmpty()
        }
    }

    def "request domain selection refuses duplicate names without modifying the caller list"() {
        given:
        def first = new DomainName(FIRST_DOMAIN)
        def second = new DomainName(SECOND_DOMAIN)
        def callerDomains = [first, second, new DomainName(FIRST_DOMAIN)]
        def log = new RefusalLogCapture()

        when:
        new SearchDomains.Named(callerDomains)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Search domains must be unique'
        callerDomains == [first, second, first]
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'search domains')

        cleanup:
        log?.close()
    }

    def "a null domain entry logs the missing entry without changing the caller list"() {
        given:
        def first = new DomainName(FIRST_DOMAIN)
        List<DomainName> callerDomains = [first, null]
        def log = new RefusalLogCapture()

        when:
        new SearchDomains.Named(callerDomains)

        then:
        thrown(NullPointerException)
        callerDomains == [first, null]
        log.assertRefusal(RefusalRule.REQUIRED_ENTRY_MISSING.label(), 'search domains')

        cleanup:
        log?.close()
    }

    def "replacing an entry through the named domains accessor is rejected and leaves the original domain in place"() {
        given:
        def original = new DomainName(FIRST_DOMAIN)
        def replacement = new DomainName(SECOND_DOMAIN)
        def named = new SearchDomains.Named([original])
        def exposed = named.domains()

        when:
        exposed.set(0, replacement)

        then:
        thrown(UnsupportedOperationException)
        verifyAll {
            !exposed.isEmpty()
            exposed.size() == 1
            exposed.first() == original
            named.domains().first() == original
        }
    }
}
