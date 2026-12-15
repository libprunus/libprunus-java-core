package org.libprunus.ai.client

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.function.UnaryOperator
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.core.bytes.Bytes
import spock.lang.AutoCleanup
import spock.lang.Specification

class ScopedRouteKeyIntegrationSpec extends Specification {
    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'the host operation receives the selected partition domain revision and base digest and its result selects the key'() {
        given:
        def captured = []
        def operation = { Bytes input ->
            captured << input
            Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(input.toArray()))
        } as UnaryOperator
        def client = host.client(digest: operation)

        when:
        def call = client.prepare(host.request(partition: 'meridian')).call()

        then:
        captured.size() == 1
        def fields = unframe(captured.first())
        verifyAll {
            fields.size() == 5
            fields.take(4).collect { new String(it, StandardCharsets.UTF_8) } ==
                ['model-cache-v2', 'meridian', 'paper-kite-cache', host.identity.revision().text()]
            fields.last().length == 32
            def digest = MessageDigest.getInstance('SHA-256').digest(captured.first().toArray())
            def key = 'pc1_' + Base64.urlEncoder.withoutPadding().encodeToString(digest)
            new String(call.request().body().toArray(), StandardCharsets.UTF_8) == '{"prompt":"Écrire «a».","key":"' + key + '"}'
            host.peer.requests().empty
        }
    }

    private static List<byte[]> unframe(Bytes framed) {
        ByteBuffer bytes = framed.asReadOnlyBuffer()
        List<byte[]> fields = []
        while (bytes.hasRemaining()) {
            int size = Math.toIntExact(bytes.getLong())
            assert size >= 0 && size <= bytes.remaining()
            byte[] field = new byte[size]
            bytes.get(field)
            fields.add(field)
        }
        fields
    }
}
