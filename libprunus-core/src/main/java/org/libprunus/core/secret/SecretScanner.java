package org.libprunus.core.secret;

import java.nio.ByteBuffer;
import java.util.Optional;

@FunctionalInterface
public interface SecretScanner {
    record Input(String occurrence, String location, ByteBuffer content) {
        public Input {
            content = content.asReadOnlyBuffer();
        }

        @Override
        public ByteBuffer content() {
            return content.asReadOnlyBuffer();
        }

        @Override
        public String toString() {
            return "Secret scan input";
        }
    }

    enum Decision {
        ALLOWED,
        BLOCKED,
        UNCONFIRMED
    }

    record Result(Decision decision, Optional<String> location) {}

    Result scan(Input input);

    static SecretScanner noOp() {
        return NoOpSecretScanner.INSTANCE;
    }
}
