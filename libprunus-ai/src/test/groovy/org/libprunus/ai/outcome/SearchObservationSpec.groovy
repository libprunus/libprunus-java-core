package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.outcome.SearchCompleteness.*
import static org.libprunus.ai.outcome.SearchIncompleteReason.*
import static org.libprunus.ai.outcome.SearchItemStatus.COMPLETED
import static org.libprunus.ai.outcome.fixture.OutcomeFacts.searchObservation

import org.libprunus.ai.identity.ProviderItemId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.fixture.OutcomeFacts
import spock.lang.Specification

class SearchObservationSpec extends Specification {

    def "items retain original identity and distinguish unknown action reasons across source states"() {
        given:
        def identity = new SearchIdentity(OutcomeFacts.responseId(), new ProviderItemId('search-item'))
        def reasons = supplied as LinkedHashSet

        when:
        def item = new SearchObservation(identity, COMPLETED, action, new SearchObservation.CompletenessReasons(reasons))
        reasons.clear()

        then:
        verifyAll {
            item.identity() == identity
            item.status() == COMPLETED
            item.completeness() == state
            item.action() == action
            item.reasons() == supplied.toSet()
        }

        where:
        state      | supplied              | action
        COMPLETE   | []                    | openAction('source')
        INCOMPLETE | [ACTION_MISSING]      | new SearchAction.Unknown()
        INCOMPLETE | [ACTION_UNRECOGNIZED] | new SearchAction.Unknown()
        INCOMPLETE | [FIELDS_MISSING]      | openAction('source')
        CONFLICT   | [ITEM_CONFLICT]       | openAction('source')
    }

    def "establishes #state directly from the supplied reasons"() {
        when:
        def completeness = new SearchObservation.CompletenessReasons(reasons.toSet())

        then:
        completeness.state() == state
        completeness.reasons() == reasons.toSet()

        where:
        reasons                         || state
        [FIELDS_MISSING]                || INCOMPLETE
        []                              || COMPLETE
        [ITEM_CONFLICT]                 || CONFLICT
        [ITEM_CONFLICT, FIELDS_MISSING] || CONFLICT
    }

    def "search facts refuse #scenario with one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(SearchObservation.packageName)
        def identity = new SearchIdentity(OutcomeFacts.responseId(), new ProviderItemId(PROBE))

        when:
        new SearchObservation(identity, COMPLETED, action, new SearchObservation.CompletenessReasons(reasons.toSet()))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario                    | reasons                               | action                     || message                                    | subject
        'known with unknown reason' | [ACTION_UNRECOGNIZED]                 | openAction(PROBE)          || 'Reasons must agree with the search action' | 'search action'
        'unknown with no reason'    | []                                    | new SearchAction.Unknown() || 'Reasons must agree with the search action' | 'search action'
        'unknown with both reasons' | [ACTION_MISSING, ACTION_UNRECOGNIZED] | new SearchAction.Unknown() || 'Reasons must agree with the search action' | 'search action'
    }

    def "consistent search facts preserve the reported action without a refusal event"() {
        given:
        def log = new RefusalLogCapture(SearchObservation.packageName)
        def identity = new SearchIdentity(OutcomeFacts.responseId(), new ProviderItemId(PROBE))
        def action = new SearchAction.Open(new ReportedUrl.Value('https://example.invalid/' + PROBE))
        def completeness = new SearchObservation.CompletenessReasons(Set.of())

        when:
        def item = new SearchObservation(identity, COMPLETED, action, completeness)

        then:
        item.action() == action
        item.completeness() == COMPLETE
        item.reasons().isEmpty()
        log.events.isEmpty()

        cleanup:
        log?.close()
    }
    def "search observation equality includes #component"() {
        given:
        def original = searchObservation()
        def compared = changes?.with { row -> searchObservation(row) }

        when:
        def matches = original.equals(compared)

        then:
        matches == expected
        compared == null || compared.equals(original) == expected
        !expected || original.hashCode() == compared.hashCode()

        where:
        component        | changes                                                         || expected
        'equal values'   | [:]                                                             || true
        'identity'       | [item: 'different-result']                                      || false
        'status'         | [status: SearchItemStatus.FAILED]                               || false
        'action'         | [target: 'https://example.org/appendix']                         || false
        'completeness'   | [reasons: []]                            || false
        'reasons'        | [reasons: [FIELDS_MISSING, ITEM_CONFLICT]] || false
        'null'           | null                                                            || false
    }

    def "incomplete search observations with different reasons compare unequal at the same completeness"() {
        given:
        def original = searchObservation(reasons: [ITEM_CONFLICT])
        def compared = searchObservation(reasons: [ITEM_CONFLICT, FIELDS_MISSING])

        when:
        def matches = original.equals(compared)

        then:
        !matches
        !compared.equals(original)
    }
    private static SearchAction.Open openAction(String path) {
        new SearchAction.Open(new ReportedUrl.Value('https://example.invalid/' + path))
    }
}
