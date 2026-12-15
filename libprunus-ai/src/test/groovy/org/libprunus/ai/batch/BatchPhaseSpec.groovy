package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.temporaryRefusal
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.time.Duration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.BatchId
import org.libprunus.ai.identity.BatchStageId
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.outcome.*
import spock.lang.Specification

class BatchPhaseSpec extends Specification {
    def 'empty result requires an affirmative status for the original input file'() {
        given:
        def batch = new RemoteBatchId(REMOTE_BATCH)
        def file = new org.libprunus.ai.identity.RemoteFileId(FILE)

        when:
        new org.libprunus.ai.protocol.BatchProtocol.StatusResponse.Ready(batch, file, Optional.empty(), Optional.empty())

        then:
        thrown(IllegalArgumentException)

        when:
        def empty = new org.libprunus.ai.protocol.BatchProtocol.StatusResponse.VerifiedEmpty(batch, file)

        then:
        empty.batch() == batch
        empty.input() == file
    }

    def "phase advance refuses #defect without committing any attempt or read"() {
        given:
        def fixture = new BatchTestData()
        def upload = fixture.uploadStage()
        def attempt = originalAttempt(upload, fixture.file().submissionProof().exchange().text())
        def other = originalAttempt(fixture.uploadStage('other'))
        def creation = fixture.creationStage()
        def creationAttempt = originalAttempt(creation)
        def accepted = fixture.accepted()
        def proof = new HandoffEvidence.Proven(attempt.exchange(), HandoffBasis.TRUSTED_RESPONSE, NOW)
        def wrongProof = new HandoffEvidence.Proven(other.exchange(), HandoffBasis.TRUSTED_RESPONSE, NOW)
        def unproven = new HandoffEvidence.Unproven()
        def outcome = new BatchSubmission.TurnedAway(temporaryRefusal(new RetryAfter.Valid(Duration.ofSeconds(2))))
        def pending = new BatchPhase.ManifestPending(fixture.preparation())
        def submitted = new BatchPhase.UploadSubmitted(attempt)
        def ready = new BatchPhase.UploadReady(upload)
        def unresolved = new BatchPhase.UploadUnresolved(attempt, unknownWrite(unproven))
        def wronglyNamed = changedAttempt(attempt, [batch: new BatchId('other-batch')])
        def wrongDigest = changedAttempt(attempt, [frozenDigest: digest(utf8('other frozen upload'))])
        def wrongExchange = changedAttempt(attempt, [exchange: other.exchange()])
        def (current, event) = switch (defect) {
            case PhaseDefect.PENDING_EVENT -> [pending, new BatchPhase.Sent(attempt)]
            case PhaseDefect.PENDING_BATCH -> [pending, new BatchPhase.PreparedUpload(fixture.uploadStage('other'))]
            case PhaseDefect.PENDING_STAGE -> {
                def request = BatchPreparation.builder().id(pending.request().id()).stage(new BatchStageId('other-upload'))
                    .members(pending.request().members()).build()
                yield [new BatchPhase.ManifestPending(request), new BatchPhase.PreparedUpload(upload)]
            }
            case PhaseDefect.VERIFIED_EVENT -> [new BatchPhase.VerifiedFile(fixture.file()), new BatchPhase.Sent(attempt)]
            case PhaseDefect.READY_EVENT -> [ready, new BatchPhase.LookupUnresolved(new BatchLookup.Uncertain())]
            case PhaseDefect.READY_STOP_PROOF -> [ready, new BatchPhase.Stopped(new BatchWriteResult(
                new BatchSubmission.NotStarted(), proof))]
            case PhaseDefect.READY_BATCH -> [ready, new BatchPhase.Sent(wronglyNamed)]
            case PhaseDefect.READY_DIGEST -> [ready, new BatchPhase.Sent(wrongDigest)]
            case PhaseDefect.SUBMITTED_STOP_PROOF -> [submitted, new BatchPhase.Stopped(new BatchWriteResult(
                new BatchSubmission.NotStarted(), wrongProof))]
            case PhaseDefect.SUBMITTED_RETRY_UNPROVEN -> [submitted, new BatchPhase.TemporarilyRefused(outcome, unproven)]
            case PhaseDefect.SUBMITTED_RETRY_WRONG_EXCHANGE -> [submitted, new BatchPhase.TemporarilyRefused(outcome, wrongProof)]
            case PhaseDefect.ACCEPTANCE_ON_UPLOAD -> [submitted, new BatchPhase.RecordedAcceptance(accepted)]
            case PhaseDefect.NONHANDOFF_UNBOUND -> [unresolved, nonhandoff(Optional.empty())]
            case PhaseDefect.NONHANDOFF_STAGE -> [unresolved, nonhandoff(Optional.of(other))]
            case PhaseDefect.NONHANDOFF_EXCHANGE -> [unresolved, nonhandoff(Optional.of(wrongExchange))]
            case PhaseDefect.NONHANDOFF_DIGEST -> [unresolved, nonhandoff(Optional.of(wrongDigest))]
            case PhaseDefect.LOOKUP_NOT_HANDOFF_EVENT -> [unresolved, new BatchPhase.LookupUnresolved(new BatchLookup.NotHandedOff())]
            case PhaseDefect.VERIFIED_UPLOAD_STAGE -> [submitted, new BatchPhase.VerifiedUpload(fixture.file('other'))]
            case PhaseDefect.VERIFIED_UPLOAD_EXCHANGE -> [new BatchPhase.UploadSubmitted(wrongExchange), new BatchPhase.VerifiedUpload(fixture.file())]
            case PhaseDefect.ACCEPTANCE_STAGE -> [
                new BatchPhase.CreationSubmitted(originalAttempt(fixture.creationStage('other'))),
                new BatchPhase.RecordedAcceptance(accepted)]
            case PhaseDefect.ACCEPTED_EVENT -> [new BatchPhase.Accepted(accepted), new BatchPhase.Sent(creationAttempt)]
            case PhaseDefect.READING_EVENT -> [new BatchPhase.Reading(fixture.read(accepted)), new BatchPhase.Sent(creationAttempt)]
            case PhaseDefect.REFUSED_PREPARATION -> [new BatchPhase.PreparationRefused(
                new BatchPreparing.Refused(BatchPreparationProblem.LIMIT_EXCEEDED)), new BatchPhase.Sent(attempt)]
            case PhaseDefect.STOPPED_WRITE -> [new BatchPhase.WriteStopped(attempt.original(),
                new BatchWriteResult(new BatchSubmission.NotStarted(), unproven)), new BatchPhase.Sent(attempt)]
            case PhaseDefect.READ_STAGE -> [new BatchPhase.Accepted(accepted),
                new BatchPhase.ReadStarted(fixture.read(fixture.accepted('other')))]
            case PhaseDefect.READ_REMOTE_BATCH -> {
                def changed = new AcceptedBatch(new RemoteBatchId('other-container'), accepted.creation(), accepted.manifest(), accepted.timing())
                yield [new BatchPhase.Accepted(accepted), new BatchPhase.ReadStarted(fixture.read(changed))]
            }
        }

        when:
        BatchPhase.advance(current, event)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid batch phase transition'
        fixture.authority.committedWrites().empty
        fixture.authority.committedReads().empty
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()

        where:
        defect << PhaseDefect.values()
    }

    private static BatchPhase.ProvedNonhandoff nonhandoff(Optional<BatchAttempt> attempt) {
        new BatchPhase.ProvedNonhandoff(new BatchAttemptAuthority.Reading.NotHandedOff(attempt))
    }

    private enum PhaseDefect {
        PENDING_EVENT, PENDING_BATCH, PENDING_STAGE, VERIFIED_EVENT, READY_EVENT, READY_STOP_PROOF, READY_BATCH,
        READY_DIGEST, SUBMITTED_STOP_PROOF, SUBMITTED_RETRY_UNPROVEN, SUBMITTED_RETRY_WRONG_EXCHANGE,
        ACCEPTANCE_ON_UPLOAD, NONHANDOFF_UNBOUND, NONHANDOFF_STAGE, NONHANDOFF_EXCHANGE, NONHANDOFF_DIGEST,
        LOOKUP_NOT_HANDOFF_EVENT, VERIFIED_UPLOAD_STAGE, VERIFIED_UPLOAD_EXCHANGE, ACCEPTANCE_STAGE,
        ACCEPTED_EVENT, READING_EVENT, REFUSED_PREPARATION, STOPPED_WRITE, READ_STAGE, READ_REMOTE_BATCH
    }

    private enum ManifestEvent { VALID_UPLOAD, DUPLICATE_MEMBER }

    def "a manifest can freeze once or retain the exact preparation refusal for #event"() {
        given:
        def fixture = new BatchTestData()
        def pending = new BatchPhase.ManifestPending(fixture.preparation())
        def upload = fixture.uploadStage()
        def refusal = new BatchPreparing.Refused(BatchPreparationProblem.DUPLICATE_MEMBER)
        def transition = switch (event) {
            case ManifestEvent.VALID_UPLOAD -> new BatchPhase.PreparedUpload(upload)
            case ManifestEvent.DUPLICATE_MEMBER -> new BatchPhase.PreparationFailed(refusal)
        }

        when:
        def next = BatchPhase.advance(pending, transition)

        then:
        verifyAll {
            def expected = switch (event) {
                case ManifestEvent.VALID_UPLOAD -> new BatchPhase.UploadReady(upload)
                case ManifestEvent.DUPLICATE_MEMBER -> new BatchPhase.PreparationRefused(refusal)
            }
            next == expected
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        event << ManifestEvent.values()
    }

    def "a nonexecution outcome retains the original consumed #entry write"() {
        given:
        def fixture = new BatchTestData()
        def stage = stageFor(fixture, entry)
        def attempt = originalAttempt(stage, 'exchange-original')
        def exchange = attempt.exchange()
        def current = switch (entry) {
            case BatchStageKind.UPLOAD -> new BatchPhase.UploadSubmitted(attempt)
            case BatchStageKind.FILE_CREATION -> new BatchPhase.CreationSubmitted(attempt)
        }
        def delay = new RetryAfter.Valid(Duration.ofSeconds(7))
        def outcome = new BatchSubmission.TurnedAway(temporaryRefusal(delay))
        def proof = new HandoffEvidence.Proven(exchange, HandoffBasis.TRUSTED_RESPONSE, NOW)

        when:
        def next = BatchPhase.advance(current, new BatchPhase.TemporarilyRefused(outcome, proof))

        then:
        verifyAll {
            next == new BatchPhase.ConfirmedNonexecution(attempt, outcome, proof)
            next.outcome().refusal().delay() == delay
            next.handoff().exchange() == exchange
        }

        when:
        BatchPhase.advance(next, new BatchPhase.Sent(attempt))

        then:
        thrown(IllegalArgumentException)
        fixture.authority.committedWrites().empty

        cleanup:
        fixture?.close()

        where:
        entry << BatchStageKind.values()
    }

    def "the phase machine preserves original evidence on #transition"() {
        given:
        def fixture = new BatchTestData()
        def upload = fixture.uploadStage()
        def creation = fixture.creationStage()
        def file = fixture.file()
        def attempt = originalAttempt(upload, file.submissionProof().exchange().text())
        def createAttempt = originalAttempt(creation, 'create-exchange')
        def accepted = fixture.accepted()
        def reading = fixture.read(accepted)
        def unknown = unknownWrite(new HandoffEvidence.Unproven())
        def stopped = new BatchWriteResult(new BatchSubmission.NotStarted(), new HandoffEvidence.Unproven())
        def lostUpload = new BatchPhase.UploadUnresolved(attempt, unknown)
        def lostCreation = new BatchPhase.CreationUnresolved(createAttempt, unknown)
        def uploadReady = new BatchPhase.UploadReady(upload)
        def creationReady = new BatchPhase.CreationReady(creation)
        def uploadSent = new BatchPhase.UploadSubmitted(attempt)
        def creationSent = new BatchPhase.CreationSubmitted(createAttempt)
        def verifiedFile = new BatchPhase.VerifiedFile(file)
        def batchAccepted = new BatchPhase.Accepted(accepted)
        def failed = new BatchPreparing.Refused(BatchPreparationProblem.BINDING_MISMATCH)
        def unresolved = new BatchPhase.LookupUnresolved(new BatchLookup.Uncertain())
        def end = new BatchRetrieval.Ended(new RetrievalPage([], reading.checkpoint(), new RetrievalUsage(0L, 0)))
        def cases = [
            'verified file prepares creation': [verifiedFile, new BatchPhase.PreparedCreation(creation), creationReady],
            'creation preparation refuses': [verifiedFile, new BatchPhase.CreationPreparationFailed(failed), verifiedFile],
            'ready upload commits original send': [uploadReady, new BatchPhase.Sent(attempt), uploadSent],
            'ready creation commits original send': [creationReady, new BatchPhase.Sent(createAttempt), creationSent],
            'ready upload stops': [uploadReady, new BatchPhase.Stopped(stopped),
                new BatchPhase.WriteStopped(attempt.original(), stopped)],
            'ready creation stops': [creationReady, new BatchPhase.Stopped(stopped),
                new BatchPhase.WriteStopped(createAttempt.original(), stopped)],
            'sent upload is verified': [uploadSent, new BatchPhase.VerifiedUpload(file), verifiedFile],
            'sent creation records original acceptance': [creationSent, new BatchPhase.RecordedAcceptance(accepted), batchAccepted],
            'sent upload keeps its stop evidence': [uploadSent, new BatchPhase.Stopped(stopped),
                new BatchPhase.WriteStopped(attempt.original(), stopped)],
            'sent creation keeps its stop evidence': [creationSent, new BatchPhase.Stopped(stopped),
                new BatchPhase.WriteStopped(createAttempt.original(), stopped)],
            'lost upload resolves to its verified file': [lostUpload, new BatchPhase.VerifiedUpload(file), verifiedFile],
            'lost creation resolves to the same accepted batch': [lostCreation,
                new BatchPhase.RecordedAcceptance(accepted), batchAccepted],
            'lookup cannot rearm lost upload': [lostUpload, unresolved, lostUpload],
            'lookup cannot rearm lost creation': [lostCreation, unresolved, lostCreation],
            'status retains the original accepted batch': [batchAccepted,
                new BatchPhase.StatusObserved(new BatchStatus.Pending()), new BatchPhase.Observed(accepted, new BatchStatus.Pending())],
            'original reservation starts reading': [batchAccepted, new BatchPhase.ReadStarted(reading), new BatchPhase.Reading(reading)],
            'finished read retains the bound result page': [new BatchPhase.Reading(reading),
                new BatchPhase.ReadFinished(end), new BatchPhase.ReadComplete(end)],
            'finished read can be unavailable without a page': [new BatchPhase.Reading(reading),
                new BatchPhase.ReadFinished(new BatchRetrieval.Unavailable()),
                new BatchPhase.ReadComplete(new BatchRetrieval.Unavailable())]
        ]
        def (current, event, expected) = cases[transition]

        when:
        def advanced = BatchPhase.advance(current, event)

        then:
        verifyAll {
            advanced == expected
            fixture.authority.committedWrites().empty
            fixture.authority.committedReads().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        transition << [
            'verified file prepares creation', 'creation preparation refuses', 'ready upload commits original send',
            'ready creation commits original send', 'ready upload stops', 'ready creation stops', 'sent upload is verified',
            'sent creation records original acceptance', 'sent upload keeps its stop evidence', 'sent creation keeps its stop evidence',
            'lost upload resolves to its verified file', 'lost creation resolves to the same accepted batch',
            'lookup cannot rearm lost upload', 'lookup cannot rearm lost creation', 'status retains the original accepted batch',
            'original reservation starts reading', 'finished read retains the bound result page',
            'finished read can be unavailable without a page'
        ]
    }

    def "a sent #stageKind write preserves its uncertainty and original consumed attempt"() {
        given:
        def fixture = new BatchTestData()
        def stage = stageFor(fixture, stageKind)
        def attempt = originalAttempt(stage)
        def result = unknownWrite(handoff)

        when:
        def next = BatchPhase.unresolved(attempt, BatchPhase.completed(stage, attempt, result))

        then:
        verifyAll {
            next.class == expectedPhase
            next.attempt() == attempt
            next.result().is(result)
            next.result().outcome() instanceof BatchSubmission.Uncertain
            fixture.authority.committedWrites().empty
            fixture.authority.committedReads().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        stageKind                    | handoff                        || expectedPhase
        BatchStageKind.UPLOAD        | new HandoffEvidence.Unproven() || BatchPhase.UploadUnresolved
        BatchStageKind.FILE_CREATION | new HandoffEvidence.Unproven() || BatchPhase.CreationUnresolved
        BatchStageKind.FILE_CREATION | confirmedHandoff()             || BatchPhase.CreationUnresolved
    }

    private static FrozenBatchStage stageFor(BatchTestData fixture, BatchStageKind kind) {
        switch (kind) {
            case BatchStageKind.UPLOAD: return fixture.uploadStage()
            case BatchStageKind.FILE_CREATION: return fixture.creationStage()
        }
        throw new AssertionError(kind)
    }

    private static HandoffEvidence.Proven confirmedHandoff() {
        new HandoffEvidence.Proven(new ExchangeId('original-exchange'), HandoffBasis.TRUSTED_RESPONSE, NOW)
    }

    private static BatchWriteResult unknownWrite(HandoffEvidence handoff) {
        def evidence = TransportEvidence.builder().problems(Set.of(ObservationProblem.TRANSPORT_UNKNOWN)).build()
        new BatchWriteResult(new BatchSubmission.Uncertain(evidence), handoff)
    }

    def "proved local nonhandoff closes the unresolved original #entry without restoring write eligibility"() {
        given:
        def fixture = new BatchTestData()
        def stage = stageFor(fixture, entry)
        def attempt = originalAttempt(stage)
        def current = BatchPhase.unresolved(attempt, unknownWrite(new HandoffEvidence.Unproven()))
        def proof = new BatchAttemptAuthority.Reading.NotHandedOff(Optional.of(attempt))

        when:
        def stopped = BatchPhase.advance(current, new BatchPhase.ProvedNonhandoff(proof))

        then:
        stopped instanceof BatchPhase.WriteStopped
        verifyAll {
            stopped.original() == attempt.original()
            stopped.result().handoff() == new HandoffEvidence.Unproven()
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        entry << BatchStageKind.values()
    }

    def "an upload cannot consume the sent event for a different original stage"() {
        given:
        def fixture = new BatchTestData()
        def stage = fixture.uploadStage()
        def ready = new BatchPhase.UploadReady(stage)
        def attempt = originalAttempt(fixture.uploadStage('other'), 'other-exchange')

        when:
        BatchPhase.advance(ready, new BatchPhase.Sent(attempt))

        then:
        thrown(IllegalArgumentException)
        ready.stage().fields().original() == stage.fields().original()
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()
    }
}
