package org.libprunus.ai.client

import static org.libprunus.ai.batch.fixture.BatchTestData.FIRST
import static org.libprunus.ai.batch.fixture.BatchTestData.SECOND

import org.libprunus.ai.batch.BatchAttemptAuthority
import org.libprunus.ai.batch.BatchMember
import org.libprunus.ai.batch.BatchPreparing
import org.libprunus.ai.batch.BatchReadAuthority
import org.libprunus.ai.batch.BatchRestoration
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.request.ToolOffer
import org.libprunus.ai.schema.Strictness
import org.libprunus.json.JsonString
import spock.lang.AutoCleanup
import spock.lang.Specification

class BatchAssemblyIntegrationSpec extends Specification {
    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'the standalone assembly exposes one batch client before any provider traffic'() {
        given:
        def client = host.client(batchAttempts: Stub(BatchAttemptAuthority), batchReads: Stub(BatchReadAuthority))

        when:
        def batches = client.batches()

        then:
        batches.is(client.batches())
        host.peer.requests().empty
    }

    def 'a restored manifest forms the original member decoding on demand and refuses a changed member'() {
        given:
        def data = new BatchTestData()
        def batches = data.open().batch()
        def client = host.client(batchAttempts: Stub(BatchAttemptAuthority), batchReads: Stub(BatchReadAuthority))
        def format = new AnswerFormat.JsonSchema(new JsonString('kite-schema'), Strictness.STRICT)
        def prepared = batches.prepare(data.preparation([
            data.member(FIRST, [generation: [format: format, maximumOutputTokens: 27]]), data.member(SECOND)]))
        assert prepared instanceof BatchPreparing.Prepared
        def snapshot = batches.saveLookup(prepared.stage())
        def restored = batches.restore(snapshot, { bytes, purpose -> true })
        assert restored instanceof BatchRestoration.Lookup
        def manifest = restored.stage().lookupFacts().orElseThrow().manifest()
        def first = new BatchMember(new CustomId(FIRST), 0)

        when:
        def decoding = client.batchDecoding(manifest, first)
        def again = client.batchDecoding(manifest, first)
        def wrongOrdinal = client.batchDecoding(manifest, new BatchMember(first.id(), 1))
        def swapped = client.batchDecoding(manifest, new BatchMember(new CustomId(SECOND), 0))
        def unknown = client.batchDecoding(manifest, new BatchMember(new CustomId('unknown'), 2))

        then:
        verifyAll {
            decoding.orElseThrow().route() == prepared.stage().original().route()
            decoding.orElseThrow().shape() == new EffectiveShape.Generation(format, new ToolOffer.AnswerOnly())
            decoding.orElseThrow().tools().isEmpty()
            decoding.orElseThrow().history().isEmpty()
            !decoding.orElseThrow().is(again.orElseThrow())
            wrongOrdinal.empty
            swapped.empty
            unknown.empty
            host.peer.requests().empty
        }

        cleanup:
        data?.close()
    }

    def 'inline creation cannot be enabled on a registered file-batch plan'() {
        given:
        def data = new org.libprunus.ai.batch.fixture.BatchTestData()

        when:
        org.libprunus.ai.protocol.fixture.BatchTestProtocol.plan(data.registration, data.protocol,
            Set.of(org.libprunus.ai.admission.AdmissionOperation.INLINE_CREATION))

        then:
        thrown(IllegalArgumentException)
        data.peer.requests().empty

        cleanup:
        data?.close()
    }

    def 'a file-batch registration without a codec fails before opening a transport'() {
        given:
        def data = new org.libprunus.ai.batch.fixture.BatchTestData()

        when:
        data.open(false)

        then:
        thrown(IllegalArgumentException)
        data.peer.requests().empty

        cleanup:
        data?.close()
    }

    def 'an attempt authority without a read authority prevents batch assembly'() {
        given:
        def builder = host.builder(batchAttempts: Stub(BatchAttemptAuthority))

        when:
        builder.build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Both batch authorities are required'
        host.peer.requests().empty
    }
}
