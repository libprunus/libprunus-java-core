package org.libprunus.ai.cache

import static org.libprunus.ai.cache.fixture.CacheTestData.projectedBlock
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.PROTOCOL
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.cache.PrefixHistory.BoundaryCandidates
import org.libprunus.ai.catalog.CacheBoundary
import org.libprunus.ai.catalog.ProtocolBlockPosition
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.fixture.TraversalGuardedInputs
import spock.lang.Specification

class PrefixHistorySpec extends Specification {
    def "retains exactly the ordered shared binding and paired occurrences before the first #difference difference"(String difference, Map changes, int expected, List<String> expectedPositions) {
        given:
        def shared = projectedBlock(position: 'shared', category: 'shared', role: 'developer', text: '{"name":"catalog","value":1}')
        def callFields = [position: 'call', category: 'call', role: 'assistant', associations: ['c1', 'i1'], text: 'Aa']
        def call = projectedBlock(callFields)
        def result = projectedBlock(position: 'result', associations: ['c1', 'i1'], text: 'answer')
        def next = projectedBlock(position: 'next', associations: ['c2', 'i1'], text: 'answer')
        def retained = [shared, call, result, next]
        def current = changes == null ? [shared, call, next, result] : [shared, projectedBlock(callFields + changes), result, next]

        when:
        int count = PrefixHistory.firstDifference(retained, current)

        then:
        verifyAll {
            count == expected
            retained.take(count).collect { it.position().path() } == expectedPositions
        }

        where:
        difference          | changes                      || expected | expectedPositions
        'category'          | [category: 'tool']            || 1        | ['shared']
        'role'              | [role: 'user']                || 1        | ['shared']
        'association IDs'   | [associations: ['c9', 'i1']]  || 1        | ['shared']
        'association order' | [associations: ['i1', 'c1']]  || 1        | ['shared']
        'position'          | [position: 'elsewhere']       || 1        | ['shared']
        'occurrence order'  | null                         || 2        | ['shared', 'call']
    }

    def "stops at the first unequal block bytes and retains the earlier legal boundary"() {
        given:
        def shared = projectedBlock(position: 'shared', category: 'shared', text: 'retained')
        def previous = projectedBlock(position: 'response', text: 'Aa')
        def current = projectedBlock(position: 'response', text: 'BB')
        def earlier = new BoundaryCandidates([(CacheBoundary.VERSION): 1, (CacheBoundary.BASE): 1], Set.of(shared.position()), ConstructionBounds.PROFILE)

        when:
        int commonLength = PrefixHistory.firstDifference([shared, previous], [shared, current])
        def retainedPositions = PrefixHistory.legalPositions([shared, current].take(commonLength), earlier)

        then:
        verifyAll {
            commonLength == 1
            retainedPositions == [shared.position()]
        }
    }

    def "chooses the last legal position before each supplied cutoff and deduplicates coincident positions"() {
        given:
        def positions = ['version', 'protected', 'base', 'prior', 'later']
        def projected = positions.collect { projectedBlock(position: it, text: it) }
        def candidates = new BoundaryCandidates([
            (CacheBoundary.CURRENT_HISTORY): 4, (CacheBoundary.BASE): 3,
            (CacheBoundary.VERSION): 2, (CacheBoundary.PRIOR_HISTORY): 3
        ], [position('version'), position('base'), position('prior'), position('later')] as Set, ConstructionBounds.PROFILE)

        when:
        def actual = PrefixHistory.legalPositions(projected, candidates)

        then:
        actual == [position('version'), position('base'), position('prior')]
    }

    def "excludes the later projected occurrence beyond the supplied cutoff"() {
        given:
        def shared = projectedBlock(position: 'shared', category: 'shared', role: 'developer', text: '{"name":"catalog","value":1}')
        def call = projectedBlock(position: 'call', category: 'call', role: 'assistant', associations: ['call-1', 'item-1'], text: 'request')
        def result = projectedBlock(position: 'result', associations: ['call-1', 'item-1'], text: 'response\r\n')
        def prefix = [shared, call, result]
        def later = projectedBlock(position: 'later', category: 'input', role: 'user', text: 'Next item')
        def projected = prefix + later
        def candidates = new BoundaryCandidates([(CacheBoundary.CURRENT_HISTORY): 3], Set.of(result.position(), later.position()), ConstructionBounds.PROFILE)

        when:
        def count = PrefixHistory.firstDifference(prefix, projected)
        def positions = PrefixHistory.legalPositions(projected, candidates)

        then:
        verifyAll {
            count == 3
            positions == [result.position()]
        }
    }

    def "yields no mark when every eligible position follows the supplied cutoff"() {
        given:
        def protectedBlock = projectedBlock(position: 'protected', text: 'opaque')
        def eligible = projectedBlock(position: 'eligible', text: 'reachable only after the cut')
        def candidates = new BoundaryCandidates([(CacheBoundary.VERSION): 1], Set.of(eligible.position()), ConstructionBounds.PROFILE)

        when:
        def positions = PrefixHistory.legalPositions([protectedBlock, eligible], candidates)

        then:
        positions.isEmpty()
    }

    def "accepts association IDs at the construction item cap"() {
        given:
        int maximum = bounds.items()
        def ids = Collections.nCopies(maximum, utf8('association'))

        when:
        def block = projectedBlock(associationBytes: ids, bounds: bounds)

        then:
        block.associationIds().size() == maximum
        block.associationIds().every { it == utf8('association') }

        where:
        bounds << [ConstructionBounds.PROFILE, withItems(2), withItems(ConstructionBounds.PROFILE.items() + 1)]
    }

    def "refuses one association above the item cap before traversing it"() {
        given:
        def ids = TraversalGuardedInputs.unreadableList(bounds.items() + 1)
        def log = new RefusalLogCapture()

        when:
        projectedBlock(associationBytes: ids, bounds: bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache association identities')

        cleanup:
        log?.close()

        where:
        bounds << [ConstructionBounds.PROFILE, withItems(2), withItems(ConstructionBounds.PROFILE.items() + 1)]
    }

    def "retains legal cache positions at the selected item limit"() {
        given:
        def positions = (0..<bounds.items()).collect { position('candidate-' + it) } as Set
        def expected = Set.copyOf(positions)

        when:
        def candidates = new BoundaryCandidates([(CacheBoundary.VERSION): 1], positions, bounds)
        positions.clear()

        then:
        candidates.legalPositions().size() == expected.size()
        candidates.legalPositions().every { expected.contains(it) }

        where:
        bounds << [ConstructionBounds.PROFILE, withItems(2), withItems(ConstructionBounds.PROFILE.items() + 1)]
    }

    def "refuses the first legal cache position above the item limit before traversal"() {
        given:
        def positions = TraversalGuardedInputs.unreadableSet(bounds.items() + 1)
        def log = new RefusalLogCapture()

        when:
        new BoundaryCandidates([(CacheBoundary.VERSION): 1], positions, bounds)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'legal cache positions')

        cleanup:
        log?.close()

        where:
        bounds << [ConstructionBounds.PROFILE, withItems(2), withItems(ConstructionBounds.PROFILE.items() + 1)]
    }

    def "refuses #scenario boundary cutoffs"(String scenario, Map cutoffs, RefusalRule rule, String subject, String message) {
        given:
        def log = new RefusalLogCapture()

        when:
        new BoundaryCandidates(cutoffs, Set.of(), ConstructionBounds.PROFILE)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario            | cutoffs                       || rule                    | subject                  | message
        'negative'          | [(CacheBoundary.VERSION): -1] || RefusalRule.NONNEGATIVE | 'cache boundary cutoff'  | 'Cache boundary cutoff must be nonnegative'
        'null key'          | [(null): 1]                   || RefusalRule.CONSTRAINT  | 'cache boundary cutoffs' | 'Cache boundary cutoffs require a boundary and an integer'
        'null value'        | [(CacheBoundary.VERSION): null] || RefusalRule.CONSTRAINT | 'cache boundary cutoffs' | 'Cache boundary cutoffs require a boundary and an integer'
        'foreign key'       | ['other-boundary': 1]         || RefusalRule.CONSTRAINT  | 'cache boundary cutoffs' | 'Cache boundary cutoffs require a boundary and an integer'
        'foreign value'     | [(CacheBoundary.VERSION): '1'] || RefusalRule.CONSTRAINT | 'cache boundary cutoffs' | 'Cache boundary cutoffs require a boundary and an integer'
    }

    def "returns #expected for supplied cutoffs #cutoffs over a single eligible block"(Map cutoffs, List<String> expected) {
        given:
        def block = projectedBlock(position: 'only')
        def candidates = new BoundaryCandidates(cutoffs, Set.of(block.position()), ConstructionBounds.PROFILE)

        when:
        def positions = PrefixHistory.legalPositions([block], candidates)

        then:
        positions.collect { it.path() } == expected

        where:
        cutoffs                       || expected
        [:]                           || []
        [(CacheBoundary.VERSION): 2]  || ['only']
    }

    def "stops comparing at the end of the shorter current prefix"() {
        given:
        def first = projectedBlock(position: 'first', text: 'matching')
        def later = projectedBlock(position: 'later', text: 'prior only')

        expect:
        PrefixHistory.firstDifference([first, later], [first]) == 1
    }

    private static ProtocolBlockPosition position(String path) {
        new ProtocolBlockPosition(PROTOCOL, path)
    }
}
