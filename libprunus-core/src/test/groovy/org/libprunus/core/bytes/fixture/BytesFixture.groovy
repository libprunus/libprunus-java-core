package org.libprunus.core.bytes.fixture

import groovy.transform.CompileStatic
import java.nio.ByteBuffer
import org.libprunus.core.bytes.Bytes
import org.libprunus.core.bytes.BytesBuilder

class BytesFixture {

    static byte[] atBound() {
        new byte[Bytes.MAXIMUM_SIZE]
    }

    static byte[] overBound() {
        new byte[Bytes.MAXIMUM_SIZE + 1]
    }

    static byte[] patterned(int size) {
        byte[] content = new byte[size]
        for (int index = 0; index < size; index++) {
            content[index] = (byte) index
        }
        content
    }

    @CompileStatic
    static void appendFrom(BytesBuilder builder, String overload, ByteBuffer source) {
        if (overload == 'array') {
            builder.append(source.array(), source.position(), source.remaining())
        } else {
            builder.append(source)
        }
    }
}
