package org.libprunus.json;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.libprunus.core.bytes.Bytes;

final class Sha256Accumulator implements Utf8Sink {

    private sealed interface Stage permits Unbound, Bound, Finished {}

    private record Unbound(MessageDigest algorithm) implements Stage {}

    private record Bound(MessageDigest algorithm) implements Stage {}

    private enum Finished implements Stage {
        INSTANCE
    }

    private Stage stage;

    Sha256Accumulator() {
        try {
            stage = new Unbound(MessageDigest.getInstance("SHA-256"));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    void bindOutput() {
        stage = switch (stage) {
            case Unbound unbound -> new Bound(unbound.algorithm());
            case Bound ignored -> throw new IllegalStateException("SHA-256 sink is already bound to an output");
            case Finished ignored -> throw new IllegalStateException("SHA-256 sink is finished");
        };
    }

    @Override
    public void write(byte[] utf8, int length) {
        switch (stage) {
            case Bound bound -> bound.algorithm().update(utf8, 0, length);
            case Unbound ignored -> throw new IllegalStateException("SHA-256 sink requires an output");
            case Finished ignored -> throw new IllegalStateException("SHA-256 sink is finished");
        }
    }

    Bytes finish() {
        MessageDigest algorithm = switch (stage) {
            case Unbound unbound -> unbound.algorithm();
            case Bound bound -> bound.algorithm();
            case Finished ignored -> throw new IllegalStateException("SHA-256 sink is finished");
        };
        Bytes hash = Bytes.copyOf(algorithm.digest());
        stage = Finished.INSTANCE;
        return hash;
    }
}
