package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.*
import static org.libprunus.ai.catalog.fixture.CatalogTestData.destination
import static org.libprunus.ai.client.fixture.PeerReply.json
import static org.libprunus.ai.protocol.fixture.BatchTestProtocol.response
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.protocol.BatchProtocol
import spock.lang.Specification

class BatchUploadRecoveryIntegrationSpec extends Specification {
    private enum Scenario { UNIQUE, IDENTICAL_BYTES, WRONG_ACCOUNT, EMPTY, AMBIGUOUS, EXHAUSTED }

    def "lookup after lost upload confirmation requires a unique original match for #scenario"() {
        given:
        def fixture = new BatchTestData(pages: 1)
        def sent = fixture.uploadStage()
        def fields = sent.fields()
        def original = fields.original()
        def attempt = originalAttempt(sent)
        fixture.authority.consume(attempt)
        def matching = fixture.match(attempt)
        def sibling = fixture.match(originalAttempt(sent, 'sibling-exchange'), 'sibling-file')
        def foreign = new BatchProtocol.SubmissionMatch(new BatchProtocol.SubmissionIdentity(original.stage(),
            attempt.exchange(), new BatchProtocol.Origin(destination('other-account'), original.route()),
            original.manifestDigest()), matching.object())
        fixture.protocol.lookups['candidates'] = {
            def candidates = switch (scenario) {
                case Scenario.UNIQUE -> [sibling, matching]
                case Scenario.IDENTICAL_BYTES -> [sibling]
                case Scenario.WRONG_ACCOUNT -> [foreign]
                case Scenario.AMBIGUOUS -> [matching, fixture.match(attempt, 'ambiguous-file')]
                case Scenario.EXHAUSTED -> [matching]
                default -> []
            }
            new BatchProtocol.LookupPage(candidates,
                scenario == Scenario.EXHAUSTED ? Optional.of(utf8('2')) : Optional.empty(), fixture.bounds)
        }
        fixture.enqueue(PeerRoute.get('/lookup/1'), json(response('candidates')))
        def fresh = fixture.open()

        when:
        def outcome = fresh.batch().lookup(original, fixture.options())

        then:
        verifyAll {
            if (scenario == Scenario.UNIQUE) {
                assert outcome instanceof BatchLookup.Found
                assert outcome.object() instanceof BatchAcceptedObject.File
                def file = outcome.object().file()
                assert file.id().text() == FILE
                assert file.fileDigest() == digest(FILE_BYTES)
                assert file.submissionProof().exchange() == attempt.exchange()
                assert file.cleanupTarget() == fixture.object(original, BatchObjectKind.INPUT, FILE)
            } else {
                assert outcome == new BatchLookup.Uncertain()
            }
            fixture.protocol.lookupRequests*.original() == [Optional.of(attempt.exchange())]
            fixture.peer.requests()*.path() == ['/lookup/1']
            fixture.authority.committedWrites() == [attempt]
        }

        cleanup:
        fixture?.close()

        where:
        scenario << Scenario.values()
    }

    def "an independently proved local nonhandoff returns the typed lookup result without a remote request"() {
        given:
        def fixture = new BatchTestData()
        def original = fixture.uploadStage().fields().original()
        def client = fixture.open().batch()

        when:
        def result = client.lookup(original, fixture.options())

        then:
        verifyAll {
            result == new BatchLookup.NotHandedOff()
            fixture.authority.committedWrites().empty
            fixture.protocol.lookupRequests.empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()
    }
}
