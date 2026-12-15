package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.text

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.schema.Strictness
import org.libprunus.json.JsonString
import spock.lang.Specification

class BatchRestorationSpec extends Specification {
    def "each saved purpose restores only its original facts for #purpose"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def file = fixture.file()
        def accepted = fixture.accepted()
        def read = fixture.read(accepted, [reservation: reserve('checkpoint')])
        def checks = []

        when:
        def snapshot = switch (purpose) {
            case BatchRecoveryPurpose.LOOKUP -> client.saveLookup(stage)
            case BatchRecoveryPurpose.UPLOADED_FILE -> client.saveUpload(file)
            case BatchRecoveryPurpose.ACCEPTED_BATCH -> client.saveAccepted(accepted)
            case BatchRecoveryPurpose.RETRIEVAL -> client.saveRead(read)
            case BatchRecoveryPurpose.CLEANUP -> client.saveCleanup(read.object())
        }
        def restored = client.restore(snapshot, { bytes, observed ->
            checks.add([bytes, observed])
            bytes == snapshot && purpose == observed
        })

        then:
        verifyAll {
            restored.class == variant
            checks == [[snapshot, purpose]]
            !text(snapshot).contains('Café')
            !text(snapshot).contains('Authorization')
            if (restored instanceof BatchRestoration.Lookup) {
                assert restored.stage() == stage.fields().original()
            }
            if (restored instanceof BatchRestoration.Upload) {
                assert restored.file().cleanupTarget() == file.cleanupTarget()
                assert restored.file().fileDigest() == file.fileDigest()
            }
            if (restored instanceof BatchRestoration.Accepted) {
                assert restored.batch().creation() == accepted.creation()
                assert restored.batch().timing().resultDeadline() == accepted.timing().resultDeadline()
            }
            if (restored instanceof BatchRestoration.Cleanup) {
                assert restored.object() == read.object()
            }
            if (restored instanceof BatchRestoration.Read) {
                assert restored.request().object() == read.object()
                assert restored.request().checkpoint().verifiedPrefix() == read.checkpoint().verifiedPrefix()
                assert restored.request().reserved().attempt() == read.reserved().attempt()
                assert restored.request().reserved().permit() == read.reserved().permit()
                assert restored.request().reserved().fence() == read.reserved().fence()
                assert restored.request().reserved().limit() == read.reserved().limit()
            }
            fixture.authority.committedWrites().empty
            fixture.authority.committedReads().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        purpose                            || variant
        BatchRecoveryPurpose.LOOKUP        || BatchRestoration.Lookup
        BatchRecoveryPurpose.UPLOADED_FILE || BatchRestoration.Upload
        BatchRecoveryPurpose.ACCEPTED_BATCH || BatchRestoration.Accepted
        BatchRecoveryPurpose.RETRIEVAL     || BatchRestoration.Read
        BatchRecoveryPurpose.CLEANUP       || BatchRestoration.Cleanup
    }

    def "a restored lookup returns the original format of each member and refuses a changed member"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def format = new AnswerFormat.JsonSchema(new JsonString('kite-schema'), Strictness.RELAXED)
        def prepared = client.prepare(fixture.preparation([
            fixture.member(FIRST, [generation: [format: format]]), fixture.member(SECOND)]))
        def snapshot = client.saveLookup(prepared.stage())

        when:
        def restored = client.restore(snapshot, { bytes, purpose -> true })
        def manifest = restored.stage().lookupFacts().orElseThrow().manifest()

        then:
        verifyAll {
            manifest.decoding(new BatchMember(new CustomId(FIRST), 0)).orElseThrow().decoding().format() == format
            manifest.decoding(new BatchMember(new CustomId(SECOND), 1)).orElseThrow().decoding().format() == new AnswerFormat.Text()
            manifest.decoding(new BatchMember(new CustomId(FIRST), 1)).isEmpty()
            manifest.decoding(new BatchMember(new CustomId(SECOND), 0)).isEmpty()
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }

    def "restoring a cleanup snapshot cannot start a read or widen its purpose"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def object = fixture.read(fixture.accepted()).object()
        def snapshot = client.saveCleanup(object)

        when:
        def refused = client.restore(snapshot, { bytes, purpose -> purpose == BatchRecoveryPurpose.RETRIEVAL })
        def cleanup = client.restore(snapshot, { bytes, purpose -> bytes == snapshot && purpose == BatchRecoveryPurpose.CLEANUP })
        ReadCheckpoint.beginning(cleanup.object())

        then:
        thrown(IllegalArgumentException)
        refused instanceof BatchRestoration.Refused
        cleanup instanceof BatchRestoration.Cleanup
        cleanup.object() == object
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()
    }
}
