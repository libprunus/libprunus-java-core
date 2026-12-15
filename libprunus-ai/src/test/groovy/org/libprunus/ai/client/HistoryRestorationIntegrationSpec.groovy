package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.nio.ByteBuffer
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.request.CommittedHistory
import org.libprunus.core.bytes.Bytes
import spock.lang.AutoCleanup
import spock.lang.Specification

class HistoryRestorationIntegrationSpec extends Specification {
    private static final String ENVELOPE = 'history snapshot envelope'
    private static final int ONE_BYTE = 1
    private static final short UNKNOWN_VERSION = Short.MAX_VALUE
    private static final int VERSION_OFFSET = Integer.BYTES

    private enum AuthorityFailure { DENIED, UNAVAILABLE }
    private enum SnapshotFault { TRUNCATED, INVALID_TURN_LENGTH, UNKNOWN_VERSION }

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'a foreign client cannot save the committed history'() {
        given:
        def original = host.client(continuations: true)
        def history = commit(original)
        def other = host.client()
        Bytes snapshot = null

        when:
        snapshot = other.saveHistory(history)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'History belongs to a different client'
            snapshot == null
            original.prepare(host.request(history: history)) instanceof Preparation.Prepared
            host.peer.requests().size() == 1
        }
    }

    def 'a client saves its history at the snapshot byte limit'() {
        given:
        def original = host.client(continuations: true)
        def expected = original.saveHistory(commit(original))
        def limited = host.client(continuations: true, bounds: snapshotBounds(expected.size()))
        def history = commit(limited)

        when:
        def saved = limited.saveHistory(history)

        then:
        verifyAll {
            saved.size() == expected.size()
            saved == expected
            host.peer.requests().size() == 2
        }
    }

    def 'saving one byte past the snapshot limit throws and returns no bytes'() {
        given:
        def original = host.client(continuations: true)
        def expected = original.saveHistory(commit(original))
        def limited = host.client(continuations: true, bounds: snapshotBounds(expected.size() - ONE_BYTE))
        def history = commit(limited)
        Bytes saved = null
        def log = new RefusalLogCapture()

        when:
        saved = limited.saveHistory(history)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'History snapshot envelope exceeds the byte limit'
            saved == null
            host.peer.requests().size() == 2
        }
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), ENVELOPE)

        cleanup:
        log?.close()
    }

    def 'an empty history round trips without a model or turns'() {
        given:
        def snapshot = host.client().saveHistory(CommittedHistory.empty())
        def recipient = host.client()
        def inspected = []

        when:
        def restored = recipient.restoreHistory(snapshot, { bytes ->
            inspected.add(bytes)
            bytes == snapshot
        })

        then:
        verifyAll {
            restored instanceof HistoryRestoration.Restored
            restored.history().model().isEmpty()
            restored.history().turns().isEmpty()
            inspected == [snapshot]
            host.peer.requests().empty
        }
    }

    def 'an authority that is #failure receives the exact snapshot and issues no history'() {
        given:
        def original = host.client(continuations: true)
        def snapshot = original.saveHistory(commit(original))
        def recipient = host.client()
        def inspected = []
        def log = new RefusalLogCapture()

        when:
        def restored = recipient.restoreHistory(snapshot, { bytes ->
            inspected.add(bytes)
            switch (failure) {
                case AuthorityFailure.DENIED -> false
                case AuthorityFailure.UNAVAILABLE -> throw new IllegalStateException('Saved history lookup unavailable')
            }
        })

        then:
        verifyAll {
            restored == new HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
            inspected == [snapshot]
            host.peer.requests().size() == 1
        }
        log.assertRefusal(RefusalRule.AUTHORITY_FAILURE.label(), ENVELOPE)

        cleanup:
        log?.close()

        where:
        failure << AuthorityFailure.values()
    }

    def 'a #fault snapshot yields no history and never reaches the authority'() {
        given:
        def original = host.client(continuations: true)
        def saved = original.saveHistory(commit(original)).toArray()
        int sequenceLengthOffset = saved.length - utf8(StandaloneCalls.ANSWER).size() - Integer.BYTES
        def supplied = switch (fault) {
            case SnapshotFault.TRUNCATED -> Bytes.copyOf(Arrays.copyOf(saved, saved.length - ONE_BYTE))
            case SnapshotFault.INVALID_TURN_LENGTH ->
                Bytes.copyOf(ByteBuffer.wrap(saved).putInt(sequenceLengthOffset, -1).array())
            case SnapshotFault.UNKNOWN_VERSION ->
                Bytes.copyOf(ByteBuffer.wrap(saved).putShort(VERSION_OFFSET, UNKNOWN_VERSION).array())
        }
        def recipient = host.client()
        def inspected = []
        def log = new RefusalLogCapture()

        when:
        def restored = recipient.restoreHistory(supplied, { bytes ->
            inspected.add(bytes)
            true
        })

        then:
        verifyAll {
            restored == new HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
            inspected.empty
            host.peer.requests().size() == 1
        }
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        fault                             || rule                         | subject
        SnapshotFault.TRUNCATED           || RefusalRule.CONTAINER_FORMAT | ENVELOPE
        SnapshotFault.INVALID_TURN_LENGTH || RefusalRule.CONTAINER_FORMAT | ENVELOPE
        SnapshotFault.UNKNOWN_VERSION     || RefusalRule.FORMAT           | 'history snapshot version'
    }

    def 'restore accepts a complete snapshot at the byte limit'() {
        given:
        def original = host.client(continuations: true)
        def history = commit(original)
        def snapshot = original.saveHistory(history)
        def recipient = host.client(bounds: snapshotBounds(snapshot.size()))
        def inspected = []

        when:
        def restored = recipient.restoreHistory(snapshot, { bytes ->
            inspected.add(bytes)
            bytes == snapshot
        })

        then:
        verifyAll {
            restored instanceof HistoryRestoration.Restored
            restored.history().turnCount() == 1
            restored.history().turnDigest(0) == history.turnDigest(0)
            inspected == [snapshot]
            host.peer.requests().size() == 1
        }
    }

    def 'restore one byte past the snapshot limit issues no history and skips authority'() {
        given:
        def original = host.client(continuations: true)
        def snapshot = original.saveHistory(commit(original))
        def recipient = host.client(bounds: snapshotBounds(snapshot.size() - ONE_BYTE))
        def inspected = []
        def log = new RefusalLogCapture()

        when:
        def restored = recipient.restoreHistory(snapshot, { bytes ->
            inspected.add(bytes)
            true
        })

        then:
        verifyAll {
            restored == new HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
            inspected.empty
            host.peer.requests().size() == 1
        }
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), ENVELOPE)

        cleanup:
        log?.close()
    }

    def 'restore refuses the pinned history before authority inspection when the receiving client only registers the current model'() {
        given:
        def pinned = identity(host.identity.key().text(), 'earlier')
        def original = host.client(continuations: true, pinnedIdentity: pinned)
        def history = commit(original, pinned)
        assert history.model() == Optional.of(pinned)
        def inspected = []
        def snapshot = original.saveHistory(history)
        def recipient = host.client()

        when:
        def restored = recipient.restoreHistory(snapshot, { bytes ->
            inspected.add(bytes)
            bytes == snapshot
        })

        then:
        verifyAll {
            restored == new HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
            inspected.empty
            recipient.prepare(host.request(history: history)) == new Preparation.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
            host.peer.requests().size() == 1
        }
    }

    def 'a fresh client sends the next turn with the exact restored replay bytes'() {
        given:
        def original = host.client(continuations: true)
        def history = commit(original)
        def snapshot = original.saveHistory(history)
        def recipient = host.client()
        assert recipient.prepare(host.request(history: history)) ==
            new Preparation.Refused(PreparationProblem.HISTORY_UNAVAILABLE)
        def restored = recipient.restoreHistory(snapshot, { it == snapshot }).history()

        when:
        def sent = host.submit(recipient, host.request(history: restored))

        then:
        verifyAll {
            sent.outcome() instanceof CallOutcome.Answered
            host.peer.requests().size() == 2
            host.peer.requests().last().body() ==
                utf8('{"prompt":"Écrire «a».","history":[' + StandaloneCalls.ANSWER + ']}')
        }
    }

    private CommittedHistory commit(ModelClient client, ModelIdentity model = host.identity) {
        def call = client.prepare(host.request(model: model)).call()
        def result = client.send(call, SendOptions.builder().window(host.time.original()).build())
        client.commit(HistoryCommitRequest.builder().prior(CommittedHistory.empty()).call(call).result(result).build())
            .history()
    }

    private static ConstructionBounds snapshotBounds(int maximum) {
        ConstructionBounds.builder().historySnapshotBytes(maximum).build()
    }
}
