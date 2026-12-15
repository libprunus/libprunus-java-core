package org.libprunus.ai.openai.batches

import static java.nio.charset.StandardCharsets.UTF_8
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.BATCH_ROUTE
import static org.libprunus.ai.openai.registration.fixture.FileBatchFixture.registration

import java.time.Instant
import org.libprunus.ai.catalog.ReceptionLimits
import org.libprunus.ai.identity.RemoteBatchId
import org.libprunus.ai.identity.RemoteFileId
import org.libprunus.ai.openai.registration.OpenAi
import org.libprunus.ai.outcome.ReceivedHeaders
import org.libprunus.ai.protocol.BatchProtocol.StatusResponse
import org.libprunus.ai.protocol.ProtocolCompiler
import org.libprunus.ai.protocol.TransportExchange.ResponseHead
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class FileBatchFinalizingIntegrationSpec extends Specification {
    def 'a finalizing batch stays pending for the input the provider names and releases neither output file'() {
        given:
        def protocol = ProtocolCompiler.compile([OpenAi.protocols()], [registration(BATCH_ROUTE, Optional.empty())], PROFILE)
            .plans().first().batchProtocol(BATCH_ROUTE).orElseThrow()
        def limits = ReceptionLimits.builder().build()
        def head = ResponseHead.builder(PROFILE).status(200).observedAt(Instant.EPOCH)
            .headers(ReceivedHeaders.builder(limits).accept('Content-Type', 'application/json').build()).build()
        def body = """{"object":"batch","id":"batch","input_file_id":"${input}","endpoint":"/v1/responses",
            "completion_window":"24h","status":"finalizing","output_file_id":"output","error_file_id":"errors"}"""

        when:
        def status = protocol.decodeStatus(head, Bytes.copyOf(body.getBytes(UTF_8)))

        then:
        verifyAll {
            status == new StatusResponse.Pending(new RemoteBatchId('batch'), new RemoteFileId(input))
            !(status instanceof StatusResponse.Ready)
        }

        where:
        input << ['input', 'another']
    }
}
