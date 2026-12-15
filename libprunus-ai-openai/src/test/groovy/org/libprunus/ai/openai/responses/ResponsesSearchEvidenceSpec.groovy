package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.fixture.ResponsesFixtures.json
import static org.libprunus.ai.outcome.SearchIncompleteReason.*

import org.libprunus.ai.outcome.ReportedUrl
import org.libprunus.ai.outcome.SearchAction
import org.libprunus.ai.outcome.SearchPattern
import org.libprunus.ai.outcome.SearchSource
import spock.lang.Specification

class ResponsesSearchEvidenceSpec extends Specification {
    private static final String ITEM = 'lookup'
    private static final String URL = 'https://example.org/reference'
    private static final ReportedUrl.Value TARGET = new ReportedUrl.Value(URL)
    private static final SearchAction.Unknown UNKNOWN = new SearchAction.Unknown()
    private static final Map FIND = [type: 'find_in_page', pattern: 'catalog']
    private static final Map OPEN = [type: 'open_page']
    private static final Map SEARCH = [type: 'search']
    private static final Map SOURCES = [sources: [[type: 'url', url: URL]]]
    private static final Map QUERIES = [queries: ['catalog', 'notes']]
    private static final Map QUERY = [query: 'catalog']
    private static final List<SearchSource> FOUND = [new SearchSource('url', TARGET)]

    def 'a reported search item keeps its identity and tags only supported action facts as complete'() {
        given:
        def item = json(payload)

        when:
        def outcome = ResponsesSearchEvidence.read(ITEM, item)

        then:
        verifyAll {
            outcome.item() == ITEM
            outcome.action() == expected
            outcome.incomplete() == Optional.ofNullable(incomplete)
        }

        where:
        payload                                      || expected                                     | incomplete
        [action: SEARCH + QUERY + QUERIES + SOURCES] || search(QUERIES.queries, QUERY.query, FOUND)  | null
        [action: SEARCH + [queries: 'catalog']]      || UNKNOWN                                      | FIELDS_MISSING
        [action: SEARCH + [queries: [1]]]            || UNKNOWN                                      | FIELDS_MISSING
        [action: SEARCH + [sources: 'catalog']]      || UNKNOWN                                      | FIELDS_MISSING
        [action: SEARCH + [sources: [[url: URL]]]]   || UNKNOWN                                      | FIELDS_MISSING
        [action: SEARCH + [sources: [[type: 'url']]] ] || search([], null, [new SearchSource('url', new ReportedUrl.Absent())]) | FIELDS_MISSING
        [action: [type: 'find_in_page', url: URL]]    || UNKNOWN                                      | FIELDS_MISSING
        [action: FIND + [url: null]]                 || findAction(new ReportedUrl.Null())                  | FIELDS_MISSING
        [action: FIND + [url: URL]]                  || findAction(TARGET)                                 | null
        [action: OPEN + [url: '']]                   || new SearchAction.Open(new ReportedUrl.Value('')) | null
        [action: [type: 'other']]                    || UNKNOWN                                      | ACTION_UNRECOGNIZED
        [action: [url: URL]]                         || UNKNOWN                                      | FIELDS_MISSING
        [:]                                          || UNKNOWN                                      | ACTION_MISSING
    }

    def 'reconciliation extends only independently reported facts and never replaces a contradictory action'() {
        given:
        def original = ResponsesSearchEvidence.read(ITEM, json(first == null ? [:] : [action: first]))
        def revision = ResponsesSearchEvidence.read(ITEM, json([action: next]))

        when:
        def result = original.reconcile(revision)

        then:
        verifyAll {
            result.item() == ITEM
            result.action() == expected
            result.incomplete() == Optional.ofNullable(incomplete)
        }

        where:
        first                           | next                              || expected                                       | incomplete
        SEARCH + SOURCES               | SEARCH + QUERIES                   || search(QUERIES.queries, null, FOUND)            | null
        SEARCH + QUERIES               | SEARCH + QUERY                     || search(QUERIES.queries, QUERY.query, [])       | null
        SEARCH + QUERY + SOURCES       | SEARCH + QUERIES + QUERY           || search(QUERIES.queries, QUERY.query, FOUND)    | null
        SEARCH                         | SEARCH + SOURCES                   || search([], null, FOUND)                       | FIELDS_MISSING
        SEARCH + QUERIES + QUERY       | SEARCH + [queries: []]             || search(QUERIES.queries, QUERY.query, [])       | ITEM_CONFLICT
        SEARCH + QUERY                 | SEARCH + [query: 'different']     || search([], QUERY.query, [])                   | ITEM_CONFLICT
        SEARCH + QUERY + QUERIES       | SEARCH + [queries: QUERIES.queries] || search(QUERIES.queries, QUERY.query, [])       | null
        FIND                           | FIND + [url: URL]                  || findAction(TARGET)                                  | null
        FIND + [url: URL]              | FIND                               || findAction(TARGET)                                  | null
        FIND                           | FIND + [pattern: 'different', url: URL] || findAction(new ReportedUrl.Absent())                 | ITEM_CONFLICT
        FIND                           | FIND + [pattern: 'catalog']       || findAction(new ReportedUrl.Absent())                 | FIELDS_MISSING
        FIND                           | OPEN + [url: URL]                  || findAction(new ReportedUrl.Absent())                 | ITEM_CONFLICT
        OPEN                           | FIND + [url: URL]                  || new SearchAction.Open(new ReportedUrl.Absent()) | ITEM_CONFLICT
        null                           | SEARCH + QUERIES                   || search(QUERIES.queries, null, [])              | null
        [type: 'other']                 | SEARCH + QUERIES                   || UNKNOWN                                       | ITEM_CONFLICT
    }

    def 'reconciliation refuses a different item and preserves the original evidence'() {
        given:
        def original = ResponsesSearchEvidence.read(ITEM, json([action: FIND + [url: URL]]))
        def neighbor = ResponsesSearchEvidence.read('neighbor', json([action: FIND + [url: URL]]))

        when:
        original.reconcile(neighbor)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Search item identity changed'
            original.item() == ITEM
            original.action() == findAction(TARGET)
            original.incomplete().isEmpty()
        }
    }

    private static SearchAction.Search search(List<String> queries, String query, List<SearchSource> sources) {
        new SearchAction.Search(queries, Optional.ofNullable(query), sources)
    }

    private static SearchAction.Find findAction(ReportedUrl target) { new SearchAction.Find(target, new SearchPattern('catalog')) }
}
