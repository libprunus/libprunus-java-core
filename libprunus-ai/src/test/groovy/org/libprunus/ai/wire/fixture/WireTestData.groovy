package org.libprunus.ai.wire.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import java.nio.ByteBuffer
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.Header
import org.libprunus.ai.wire.HttpMethod
import org.libprunus.core.bytes.Bytes

final class WireTestData {

    static FrozenRequest frozenRequest(Map fields = [:]) {
        def values = [method: HttpMethod.POST, path: '/', headers: [], body: bytes('')] + fields
        new FrozenRequest(values.method, values.path, values.headers, values.body)
    }

    static FrozenRequest boundedFrozenRequest(Map fields, ConstructionBounds bounds) {
        def values = [method: HttpMethod.POST, path: '/', headers: [], body: bytes('')] + fields
        FrozenRequest.builder(bounds)
            .method(values.method).path(values.path).headers(values.headers).body(values.body).build()
    }

    static Header header(String name, String value) {
        Header.builder().name(name).value(value).build()
    }

    static Bytes bytes(String text) {
        Bytes.copyOf(text.getBytes(UTF_8))
    }

    static ByteBuffer buffer(String text) {
        ByteBuffer.wrap(text.getBytes(UTF_8))
    }

    static String text(Bytes bytes) {
        new String(bytes.toArray(), UTF_8)
    }
}
