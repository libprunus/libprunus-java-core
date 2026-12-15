package org.libprunus.ai.openai.batches

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.registration

import java.time.Instant
import org.libprunus.ai.batch.BatchCleanup
import org.libprunus.ai.batch.BatchObject
import org.libprunus.ai.batch.BatchRecoveryAuthority
import org.libprunus.ai.batch.BatchRecoveryPurpose
import org.libprunus.ai.batch.BatchRestoration
import org.libprunus.ai.batch.fixture.BatchAuthorityFixture
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.client.fixture.PeerReply
import org.libprunus.ai.client.fixture.PeerRoute
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.openai.registration.fixture.FileBatchHarness
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.protocol.BatchProtocol.ExactObject
import org.libprunus.ai.protocol.BatchProtocol.Locator
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.protocol.TransportExchange.ResponseHead
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class OpenAiFileCleanupIntegrationSpec extends Specification {
    private enum Handle { FRESH, RESTORED }

    private static final ExactObject TARGET = new ExactObject(new RemoteFileId('file-leaf'), new Locator.Immutable())
    private static final String DELETION = '{"id":"file-leaf","object":"file","deleted":true}'

    private final BatchProtocol.Disposal protocol = ProtocolCompiler.compile([OpenAi.protocols()],
        [registration(BATCH_ROUTE, Optional.empty())], PROFILE).plans().first().batchProtocol(BATCH_ROUTE).orElseThrow()

    def 'deletes the exact file by its immutable ID with a bodyless DELETE'() {
        when:
        def request = protocol.encodeCleanup(TARGET)

        then:
        verifyAll {
            request.method().name() == 'DELETE'
            request.path() == '/v1/files/file-leaf'
            request.headers().empty
            request.body().size() == 0
        }
    }

    def 'refuses to delete a target whose location is a version'() {
        when:
        def request = protocol.encodeCleanup(new ExactObject(new RemoteFileId('file-leaf'),
            new Locator.Versioned('generation', PROFILE)))

        then:
        thrown(IllegalArgumentException)
        request == null
    }

    def 'confirms absence only as the exact object the acknowledgment names'() {
        when:
        def absent = protocol.verifiedAbsent(head(status), bytes(body))

        then:
        verifyAll {
            absent == expected
            absent.filter { it == TARGET }.isPresent() == matchesTarget
        }

        where:
        status | body                                          || expected                                                          | matchesTarget
        200    | DELETION                                      || Optional.of(TARGET)                                               | true
        200    | DELETION.replace('file-leaf', 'file-stem')    || Optional.of(new ExactObject(new RemoteFileId('file-stem'), new Locator.Immutable())) | false
        200    | DELETION.replace('true', 'false')             || Optional.empty()                                                  | false
        200    | DELETION.replace('"file"', '"batch"')         || Optional.empty()                                                  | false
        200    | '{"id":"file-leaf"'                           || Optional.empty()                                                  | false
        404    | DELETION                                      || Optional.empty()                                                  | false
    }

    def 'a versioned original never matches an acknowledgment of the immutable file of the same ID'() {
        given:
        def versioned = new ExactObject(new RemoteFileId('file-leaf'), new Locator.Versioned('generation', PROFILE))

        when:
        def absent = protocol.verifiedAbsent(head(200), bytes(DELETION))

        then:
        verifyAll {
            absent.isPresent()
            absent.filter { it == versioned }.empty
        }
    }

    def 'cleanup through the public client verifies the exact file only on a matching acknowledgment'() {
        given:
        def harness = new FileBatchHarness()
        def target = FileBatchClientFlow.uploaded(harness).cleanupTarget()
        def proofs = []
        harness.authority().deletion { object, exchange ->
            Optional.of(BatchAuthorityFixture.handoff(object, exchange) { Bytes evidence ->
                proofs.add(new String(evidence.toArray(), UTF_8))
                true
            })
        }
        harness.script().on(PeerRoute.delete('/v1/files/file-leaf'), reply)
        def deletions = { harness.peer().requests().findAll { it.method() == 'DELETE' } }

        when:
        def result = harness.client().clean(handle == Handle.RESTORED ? restore(harness, target) : target, harness.options())

        then:
        verifyAll {
            result == expected
            deletions()*.path() == ['/v1/files/file-leaf']
            deletions()*.bodyText() == ['']
            harness.authority().deletionClaims() == 1
            proofs == expectedProofs
        }

        cleanup:
        harness?.close()

        where:
        handle           | reply                                                     || expected                      | expectedProofs
        Handle.FRESH     | PeerReply.json(DELETION)                                  || BatchCleanup.State.VERIFIED   | [DELETION]
        Handle.RESTORED  | PeerReply.json(DELETION)                                  || BatchCleanup.State.VERIFIED   | [DELETION]
        Handle.FRESH     | PeerReply.json(DELETION.replace('file-leaf', 'file-stem')) || BatchCleanup.State.PENDING   | []
        Handle.FRESH     | PeerReply.json(DELETION.replace('true', 'false'))          || BatchCleanup.State.PENDING   | []
        Handle.FRESH     | PeerReply.status(404, '{}')                               || BatchCleanup.State.PENDING   | []
        Handle.FRESH     | PeerReply.drop()                                          || BatchCleanup.State.PENDING   | []
    }

    def 'cleanup through the public client sends nothing when the authority hands out no deletion'() {
        given:
        def harness = new FileBatchHarness()
        def target = FileBatchClientFlow.uploaded(harness).cleanupTarget()

        when:
        def result = harness.client().clean(target, harness.options())

        then:
        verifyAll {
            result == BatchCleanup.State.UNAVAILABLE
            harness.authority().deletionClaims() == 1
            harness.peer().requests().every { it.method() != 'DELETE' }
        }

        cleanup:
        harness?.close()
    }

    private BatchObject restore(FileBatchHarness harness, BatchObject target) {
        def client = harness.client()
        def authority = Stub(BatchRecoveryAuthority) {
            verified(_, _) >> { bytes, purpose -> purpose == BatchRecoveryPurpose.CLEANUP }
            verifiedImmutable(_, _, _) >> { protocol, adapter, object -> object == target }
        }
        (client.restore(client.saveCleanup(target), authority) as BatchRestoration.Cleanup).object()
    }

    private static ResponseHead head(int status) {
        def headers = ReceivedHeaders.builder(ReceptionLimits.builder().build())
            .accept('Content-Type', 'application/json').build()
        ResponseHead.builder(PROFILE).status(status).observedAt(Instant.EPOCH).headers(headers).build()
    }

    private static Bytes bytes(String text) {
        Bytes.copyOf(text.getBytes(UTF_8))
    }
}
