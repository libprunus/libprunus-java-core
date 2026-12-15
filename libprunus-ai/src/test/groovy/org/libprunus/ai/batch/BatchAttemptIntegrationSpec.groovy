package org.libprunus.ai.batch

import static org.libprunus.ai.batch.BatchAttemptClaim.*
import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.credential.fixture.FixtureWorkers.race
import static org.libprunus.ai.outcome.HandoffStopReason.*

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.outcome.HandoffEvidence
import spock.lang.Specification

class BatchAttemptIntegrationSpec extends Specification {
    def "two batch clients sharing a committed attempt can start only one upload"() {
        given:
        def fixture = BatchTestData.withFirstByteRelay()
        def first = fixture.open()
        def second = fixture.open()
        def stage = fixture.uploadStage()
        def original = stage.fields().original()
        def seen = new AtomicInteger()
        fixture.authority.consumeBarrier = new CyclicBarrier(2)
        fixture.relay.onFirstByte = {
            assert fixture.authority.read(original) instanceof BatchAttemptAuthority.Reading.Sent
            seen.incrementAndGet()
        }
        fixture.acceptWrite('/upload')

        when:
        def results = race([
            { first.batch().upload(stage, fixture.options()) } as Callable,
            { second.batch().upload(fixture.uploadStage(), fixture.options()) } as Callable
        ])

        then:
        def outcomes = results*.outcome()
        def accepted = results.findAll { it.outcome() instanceof BatchSubmission.Accepted }
        verifyAll {
            accepted.size() == 1
            accepted[0].handoff() instanceof HandoffEvidence.Proven
            accepted[0].handoff().exchange() == fixture.authority.committedWrites().first().exchange()
            outcomes.count(new BatchSubmission.StoppedBeforeHandoff(BATCH_ATTEMPT_CONSUMPTION_CLOSED)) == 1
            fixture.authority.committedWrites()*.original() == [original]
            fixture.authority.consumeCalls.get() == 2
            seen.get() == 1
            fixture.peer.requests()*.path() == ['/upload']
        }

        cleanup:
        fixture?.close()
    }

    def "#entry with a #claim original attempt returns its distinct stop and zero peer bytes"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open()
        def stage = entry == 'upload' ? fixture.uploadStage() : fixture.creationStage()
        fixture.authority.refusal = claim

        when:
        def result = entry == 'upload' ? client.batch().upload(stage, fixture.options()) :
            client.batch().createFile(stage, fixture.options())

        then:
        verifyAll {
            result.outcome() == new BatchSubmission.StoppedBeforeHandoff(reason)
            result.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.consumeCalls.get() == 1
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }
        def returned = client.capacity().tryReserve().orElseThrow()
        client.capacity().tryReserve().isEmpty()

        cleanup:
        returned?.close()
        fixture?.close()

        where:
        entry        | claim       || reason
        'upload'     | CLOSED      || BATCH_ATTEMPT_CONSUMPTION_CLOSED
        'upload'     | UNAVAILABLE || BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE
        'createFile' | CLOSED      || BATCH_ATTEMPT_CONSUMPTION_CLOSED
        'createFile' | UNAVAILABLE || BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE
    }

    def "local capacity refusal happens before the original attempt can be consumed"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open()
        def held = client.capacity().tryReserve().orElseThrow()
        def stage = fixture.uploadStage()

        when:
        def result = client.batch().upload(stage, fixture.options())

        then:
        verifyAll {
            result.outcome() == new BatchSubmission.StoppedBeforeHandoff(ADMISSION)
            result.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.consumeCalls.get() == 0
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        held?.close()
        fixture?.close()
    }

    def "a sent commit acknowledged #timing the original cutoff can start only before it"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage('17', Optional.of(NOW.plusSeconds(2)))
        fixture.authority.afterSentCommit = { fixture.clock.advance(elapsed) }
        fixture.acceptWrite('/upload')

        when:
        def result = client.upload(stage, fixture.options())

        then:
        verifyAll {
            def committed = fixture.authority.committedWrites()
            assert committed*.original() == [stage.fields().original()]
            if (allowsWrite) {
                assert result.outcome() instanceof BatchSubmission.Accepted
                assert result.handoff() instanceof HandoffEvidence.Proven
                assert result.handoff().exchange() == committed.first().exchange()
                assert fixture.peer.requests()*.path() == ['/upload']
            } else {
                assert result.outcome() == new BatchSubmission.NotStarted()
                assert result.handoff() == new HandoffEvidence.Unproven()
                assert fixture.peer.requests().empty
            }
        }

        cleanup:
        fixture?.close()

        where:
        timing   | elapsed                      || allowsWrite
        'before' | Duration.ofMillis(1999)       || true
        'at'     | Duration.ofSeconds(2)         || false
        'after'  | Duration.ofMillis(2001)       || false
    }

    def "an unacknowledged sent commit survives a fresh client while a failed commit leaves no sent record"() {
        given:
        def fixture = new BatchTestData()
        def first = fixture.open()
        def stage = fixture.uploadStage()
        fixture.authority.loseSentAcknowledgement = commits
        fixture.authority.refusal = commits ? null : UNAVAILABLE

        when:
        def initial = first.batch().upload(stage, fixture.options())
        closeSender(first)
        fixture.authority.loseSentAcknowledgement = false
        def fresh = fixture.open()
        def replay = fresh.batch().upload(fixture.uploadStage(), fixture.options())

        then:
        verifyAll {
            initial.outcome() == new BatchSubmission.StoppedBeforeHandoff(BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE)
            initial.handoff() == new HandoffEvidence.Unproven()
            replay.outcome() == new BatchSubmission.StoppedBeforeHandoff(replayReason)
            replay.handoff() == new HandoffEvidence.Unproven()
            fixture.authority.committedWrites()*.original() == (commits ? [stage.fields().original()] : [])
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        commits || replayReason
        true    || BATCH_ATTEMPT_CONSUMPTION_CLOSED
        false   || BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE
    }
}
