package org.libprunus.ai.outcome

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItemsAndIdentifierLength
import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.outcome.fixture.OutcomeFacts.boundedSearchAction
import static org.libprunus.ai.outcome.fixture.OutcomeFacts.searchAction
import static org.libprunus.ai.routing.fixture.TraversalGuardedInputs.unreadableList

import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class SearchActionSpec extends Specification {

    private static final String MALFORMED = PROBE + new String([0xD800 as char] as char[])


    def "search owns ordered queries and sources and preserves absent null and present URL states"() {
        given:
        def log = new RefusalLogCapture()
        def queries = ['tide tables', 'reef charts']
        def urls = [new ReportedUrl.Absent(), new ReportedUrl.Null(), new ReportedUrl.Value('https://example.invalid/source')]
        def sources = urls.collect { new SearchSource('web', it) }

        when:
        def action = searchAction(queries: queries, reportedQuery: 'reported phrase', sources: sources)
        queries.reverse(true)
        sources.clear()

        then:
        verifyAll {
            action.queries() == ['tide tables', 'reef charts']
            action.reportedQuery() == Optional.of('reported phrase')
            action.sources()*.url() == urls
        }
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "search #field accepts the exact #cap item cap"() {
        given:
        def source = new SearchSource('web', new ReportedUrl.Null())
        def bounds = withItems(cap)
        def queries = Collections.nCopies(queryCount, 'reef')
        def sources = Collections.nCopies(sourceCount, source)
        def log = new RefusalLogCapture()

        when:
        def action = construction.invoke(
            { searchAction(queries: queries, sources: sources) },
            { boundedSearchAction([queries: queries, sources: sources], bounds) })

        then:
        action.queries() == queries
        action.sources() == sources
        action.reportedQuery().isEmpty()
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        field | construction | cap | queryCount | sourceCount
        'queries' | ConstructionEntryPoint.DEFAULT | 1_024 | 1_024 | 1
        'sources' | ConstructionEntryPoint.DEFAULT | 1_024 | 1 | 1_024
        'queries' | ConstructionEntryPoint.CONFIGURED | 2 | 2 | 1
        'sources' | ConstructionEntryPoint.CONFIGURED | 2 | 1 | 2
        'queries' | ConstructionEntryPoint.CONFIGURED | 1_025 | 1_025 | 1
        'sources' | ConstructionEntryPoint.CONFIGURED | 1_025 | 1 | 1_025
    }

    def "search #field refuses the first item over the #cap cap before traversal"() {
        given:
        def bounds = withItems(cap)

        def log = new RefusalLogCapture()

        when:
        construction.invoke(
            { searchAction(queries: queries, sources: sources) },
            { boundedSearchAction([queries: queries, sources: sources], bounds) })

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), subject)

        cleanup:
        log?.close()

        where:
        field | construction | cap | queries | sources || subject
        'queries' | ConstructionEntryPoint.DEFAULT | 1_024 | unreadableList(1_025) | [new SearchSource('web', new ReportedUrl.Null())] || 'search query count'
        'sources' | ConstructionEntryPoint.DEFAULT | 1_024 | ['reef'] | unreadableList(1_025) || 'search source count'
        'queries' | ConstructionEntryPoint.CONFIGURED | 2 | unreadableList(3) | [new SearchSource('web', new ReportedUrl.Null())] || 'search query count'
        'sources' | ConstructionEntryPoint.CONFIGURED | 2 | ['reef'] | unreadableList(3) || 'search source count'
        'queries' | ConstructionEntryPoint.CONFIGURED | 1_025 | unreadableList(1_026) | [new SearchSource('web', new ReportedUrl.Null())] || 'search query count'
        'sources' | ConstructionEntryPoint.CONFIGURED | 1_025 | ['reef'] | unreadableList(1_026) || 'search source count'
    }

    def "search action refuses #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture()
        def source = new SearchSource(PROBE, new ReportedUrl.Absent())

        when:
        searchAction(queries: Collections.nCopies(queryCount, query), reportedQuery: reportedQuery,
                sources: Collections.nCopies(sourceCount, source))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject, PROBE)

        cleanup:
        log?.close()

        where:
        scenario                 | queryCount | query     | reportedQuery | sourceCount || message                                          | rule | subject
        'query count'            | 1_025      | PROBE    | null        | 0           || 'Collection exceeds the construction item limit' | RefusalRule.LIMIT_EXCEEDED | 'search query count'
        'source count'           | 1          | PROBE    | null        | 1_025       || 'Collection exceeds the construction item limit' | RefusalRule.LIMIT_EXCEEDED | 'search source count'
        'malformed query'        | 1          | MALFORMED | null        | 0           || 'Search query contains an unpaired surrogate'   | RefusalRule.UNPAIRED_SURROGATE | 'search query'
        'malformed reported query' | 1          | PROBE    | MALFORMED   | 0           || 'Reported query contains an unpaired surrogate'   | RefusalRule.UNPAIRED_SURROGATE | 'reported query'
    }

    def "search action equality distinguishes #component across construction profiles"() {
        given:
        def bounds = withItemsAndIdentifierLength(8, 64)
        def original = searchAction(queries: ['route'], reportedQuery: 'map', sources: [
            new SearchSource('web', new ReportedUrl.Value('https://example.org/catalogue'))
        ])
        def compared = queries?.with { value ->
            boundedSearchAction([queries: value, reportedQuery: reportedQuery, sources: [new SearchSource('web', url)]], bounds)
        }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        component               | queries      | reportedQuery | url                                                          || equal
        'equivalent components' | ['route']    | 'map'       | new ReportedUrl.Value('https://example.org/catalogue')         || true
        'queries'               | ['schedule'] | 'map'       | new ReportedUrl.Value('https://example.org/catalogue')         || false
        'reported query'          | ['route']    | null        | new ReportedUrl.Value('https://example.org/catalogue')         || false
        'sources'               | ['route']    | 'map'       | new ReportedUrl.Absent()                                       || false
        'null'                  | null           | null        | new ReportedUrl.Absent()                                       || false
    }
    def "a find action retains its reported target and pattern"() {
        given:
        def target = new ReportedUrl.Value('https://example.invalid/tides')

        when:
        def action = new SearchAction.Find(target, new SearchPattern('high tide'))

        then:
        action.target() == target
        action.pattern() == new SearchPattern('high tide')
    }

    def "a find action refuses a missing #subject"() {
        given:
        def log = new RefusalLogCapture(SearchAction.packageName)

        when:
        new SearchAction.Find(target, pattern)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(RefusalRule.REQUIRED.label(), subject)

        cleanup:
        log?.close()

        where:
        target                                         | pattern     || subject       | message
        null                                           | new SearchPattern('high tide') || 'find action url state' | 'Find action url state is required'
        new ReportedUrl.Value('https://example.invalid') | null        || 'find pattern' | 'Find pattern is required'
    }
}
