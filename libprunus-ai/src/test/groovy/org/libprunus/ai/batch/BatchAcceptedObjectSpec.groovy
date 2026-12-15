package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.outcome.HandoffEvidence
import spock.lang.Specification

class BatchAcceptedObjectSpec extends Specification {
    def "the accepted upload keeps its original exact cleanup object without starting file creation"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def original = stage.fields().original()
        fixture.acceptWrite('/upload')

        when:
        def result = client.upload(stage, fixture.options())

        then:
        verifyAll {
            result.outcome() instanceof BatchSubmission.Accepted
            result.outcome().object() instanceof BatchAcceptedObject.File
            result.handoff() instanceof HandoffEvidence.Proven
            def upload = result.outcome().object().file()
            upload.id().text() == FILE
            upload.fileDigest() == digest(FILE_BYTES)
            upload.upload() == original
            upload.submissionProof().stage() == original
            upload.submissionProof().exchange() == result.handoff().exchange()
            upload.cleanupTarget() == fixture.object(original, BatchObjectKind.INPUT, FILE)
            fixture.authority.committedWrites()*.original() == [original]
            fixture.peer.requests()*.bodyText() == [UPLOAD_BODY]
            fixture.authority.acceptanceCalls.get() == 0
        }

        cleanup:
        fixture?.close()
    }
}
