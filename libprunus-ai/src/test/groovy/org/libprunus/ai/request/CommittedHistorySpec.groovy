package org.libprunus.ai.request

import static org.libprunus.ai.catalog.fixture.CatalogTestData.NAMING_LIMITS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.entry
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.catalog.ModelCatalog
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ModelIdentity
import spock.lang.Specification

class CommittedHistorySpec extends Specification {
    private static final ModelIdentity MODEL = identity('ledger', 'original')
    private static final ModelIdentity NEIGHBOR = identity('ledger', 'neighbor')
    private static final String ORIGINAL = 'first recorded turn'
    private enum Append { FOREIGN_ISSUER, FOREIGN_MODEL, EMPTY_RECORD, NEGATIVE_RESULTS }

    private static CommittedHistory.Issuer newIssuer() {
        new CommittedHistory.Issuer({ model ->
            ModelCatalog.assemble([:], [entry(model: model)], NAMING_LIMITS).pinned(model).orElseThrow().semantics()
        })
    }

    def "empty history calls return distinct instances with equal values and hashes"() {
        given:
        def first = CommittedHistory.empty()

        when:
        def second = CommittedHistory.empty()

        then:
        verifyAll {
            first == second
            first.hashCode() == second.hashCode()
            !first.is(second)
        }
    }

    def "empty committed history has neither a model nor a turn"() {
        given:
        CommittedHistory history

        when:
        history = CommittedHistory.empty()

        then:
        verifyAll {
            history.model().isEmpty()
            history.turns().isEmpty()
        }
    }

    def 'restoring ordered turns preserves their replay bytes, digests, and tool-result positions'() {
        given:
        def issuer = newIssuer()
        def recipient = newIssuer()
        def prior = issuer.append(CommittedHistory.empty(), MODEL, utf8(ORIGINAL), 0)
        def original = issuer.append(prior, MODEL, utf8('response with two results'), 2)
        def snapshot = issuer.save(original, ConstructionBounds.PROFILE)
        def expectedReplay = issuer.replay(original, MODEL)

        when:
        def restored = recipient.restore(snapshot, ConstructionBounds.PROFILE, { it == snapshot }).orElseThrow()

        then:
        verifyAll {
            restored.model() == Optional.of(MODEL)
            restored.turns().size() == 2
            restored.turns().size() == original.turns().size()
            restored.turns()*.digest() == original.turns()*.digest()
            restored.turns()*.results == [0, 2]
            recipient.replay(restored, MODEL) == expectedReplay
            !issuer.owns(restored, MODEL)
        }
    }

    def 'restoring a history preserves a model identity using the unrestricted identifier alphabet'() {
        given:
        def bounds = ConstructionBounds.builder()
            .identifierAlphabet(ConstructionBounds.IdentifierAlphabet.UNRESTRICTED).build()
        def model = identity('ledger', '\ufeffédition', bounds)
        def issuer = newIssuer()
        def recipient = newIssuer()
        def history = issuer.append(CommittedHistory.empty(), model, utf8(ORIGINAL), 0)
        def snapshot = issuer.save(history, bounds)

        when:
        def restored = recipient.restore(snapshot, bounds, { it == snapshot }).orElseThrow()

        then:
        verifyAll {
            restored.model() == Optional.of(model)
            recipient.replay(restored, model) == [utf8(ORIGINAL)]
            !recipient.owns(restored, MODEL)
        }
    }

    def 'an append extends only the returned issued history with the exact replay order and result positions'() {
        given:
        def issuer = newIssuer()
        def original = issuer.append(CommittedHistory.empty(), MODEL, utf8(ORIGINAL), 1)
        def equalBytes = issuer.append(CommittedHistory.empty(), MODEL, utf8(ORIGINAL), 1)
        def value = utf8('response with two results')

        when:
        def appended = issuer.append(original, MODEL, value, 2)

        then:
        verifyAll {
            issuer.replay(appended, MODEL) == [utf8(ORIGINAL), value]
            issuer.replay(original, MODEL) == [utf8(ORIGINAL)]
            appended.model() == Optional.of(MODEL)
            appended.turns().last().results == 2
            appended.turns().first().digest() == equalBytes.turns().first().digest()
            !original.equals(equalBytes)
            [original, equalBytes].toSet().size() == 2
            !CommittedHistory.empty().equals(original)
            !CommittedHistory.empty().equals(null)
        }
    }

    def 'a refused append preserves the issued history and publishes no new sequence'() {
        given:
        def issuer = newIssuer()
        def neighbor = newIssuer()
        def original = issuer.append(CommittedHistory.empty(), MODEL, utf8(ORIGINAL), 1)
        def expected = issuer.replay(original, MODEL)
        def selected = scenario == Append.FOREIGN_ISSUER ? neighbor : issuer
        def model = scenario == Append.FOREIGN_MODEL ? NEIGHBOR : MODEL
        def sequence = utf8(scenario == Append.EMPTY_RECORD ? '' : 'neighbor turn')

        when:
        selected.append(original, model, sequence, scenario == Append.NEGATIVE_RESULTS ? -1 : 0)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid committed turn'
            issuer.replay(original, MODEL) == expected
            !neighbor.owns(original, MODEL)
            !issuer.owns(original, NEIGHBOR)
        }

        where:
        scenario << Append.values()
    }

    def 'a different model cannot read replay bytes from the original history issuer'() {
        given:
        def issuer = newIssuer()
        def original = issuer.append(CommittedHistory.empty(), MODEL, utf8(ORIGINAL), 1)

        when:
        issuer.replay(original, NEIGHBOR)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'History belongs to a different client or model'
        issuer.replay(original, MODEL) == [utf8(ORIGINAL)]
    }
}
