package org.libprunus.crypto.zip.fixture

import java.security.SecureRandom

class FixedRandom extends SecureRandom {
    private final byte[] bytes

    FixedRandom(byte[] bytes) {
        this.bytes = bytes
    }

    @Override
    void nextBytes(byte[] destination) {
        System.arraycopy(bytes, 0, destination, 0, destination.length)
    }
}
