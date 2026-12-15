package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.outcome.HandoffBasis
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.ObservationProblem
import org.libprunus.ai.outcome.TransportEvidence
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchWriteResolutionIntegrationSpec extends Specification {
    private static final String UPLOAD_PATH = '/upload'

    def "upload confirmation #reply cannot publish an uploaded file or consume another attempt"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def reported = TransportEvidence.builder().problems(Set.of(ObservationProblem.RESPONSE_INVALID)).build()
        fixture.protocol.writes['reply'] = { operation, head ->
            switch (reply) {
                case Reply.WRONG_EXCHANGE -> new BatchProtocol.WriteResponse.Accepted(
                    fixture.match(originalAttempt(stage, 'different-exchange')))
                case Reply.UNCERTAIN -> new BatchProtocol.WriteResponse.Uncertain(reported)
                case Reply.CLASSIFIER_FAILURE -> throw new IllegalStateException('Classification failed')
            }
        }
        fixture.enqueue(PeerRoute.post(UPLOAD_PATH), json(response('reply')))

        when:
        def result = client.upload(stage, fixture.options())

        then:
        result.outcome() instanceof BatchSubmission.Uncertain
        verifyAll {
            if (reply == Reply.UNCERTAIN) {
                assert result.outcome().evidence() == reported
            } else {
                assert result.outcome().evidence().status() == Optional.of(200)
            }
            fixture.authority.consumeCalls.get() == 1
            fixture.authority.committedWrites().size() == 1
            fixture.authority.committedWrites().first().original() == stage.fields().original()
            fixture.authority.acceptanceCalls.get() == 0
            fixture.peer.requests().size() == 1
            fixture.peer.requests().first().path() == UPLOAD_PATH
        }

        cleanup:
        fixture?.close()

        where:
        reply << Reply.values()
    }

    def "a confirmed upload keeps the original first-write proof when classifying the response"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def observed = []
        fixture.protocol.writes['written'] = { originalWrite, head ->
            observed.add(originalWrite)
            fixture.accept(originalWrite)
        }
        fixture.enqueue(PeerRoute.post(UPLOAD_PATH), json(response('written')))
        fixture.beforeReply(PeerRoute.post(UPLOAD_PATH)) {
            fixture.proveFirstWrite(fixture.authority.committedWrites().first())
        }

        when:
        def result = client.upload(stage, fixture.options())

        then:
        result.outcome() instanceof BatchSubmission.Accepted
        result.outcome().object() instanceof BatchAcceptedObject.File
        fixture.authority.committedWrites().size() == 1
        def attempt = fixture.authority.committedWrites().first()
        observed.size() == 1
        def original = observed.first()
        verifyAll {
            original instanceof BatchProtocol.OriginalWrite.Upload
            original.identity().stage() == stage.fields().original().stage()
            original.identity().exchange() == attempt.exchange()
            original.identity().origin().destination() == stage.fields().original().destination()
            original.identity().origin().route() == stage.fields().original().route()
            original.identity().manifestDigest() == stage.fields().manifest().digest()
            original.fileDigest() == digest(FILE_BYTES)
            result.handoff() == new HandoffEvidence.Proven(attempt.exchange(), HandoffBasis.VERIFIED_FIRST_WRITE, NOW)
            result.outcome().object().file().submissionProof().exchange() == attempt.exchange()
            fixture.authority.consumeCalls.get() == 1
            fixture.authority.acceptanceCalls.get() == 0
            fixture.peer.requests().size() == 1
            fixture.peer.requests().first().path() == UPLOAD_PATH
        }

        cleanup:
        fixture?.close()
    }

    private enum Reply {
        WRONG_EXCHANGE, UNCERTAIN, CLASSIFIER_FAILURE
    }
}
