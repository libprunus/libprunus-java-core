package org.libprunus.core.credential;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

@FunctionalInterface
public interface CredentialSource {
    CredentialUseResult useOnce(CredentialUseRequest request, CredentialConsumer consumer);

    enum Purpose {
        MODEL,
        OUTBOUND,
        SIGNING
    }

    record Binding(String recipient, Optional<String> reference, Optional<String> algorithm) {
        public Binding {
            Objects.requireNonNull(recipient);
            Objects.requireNonNull(reference);
            Objects.requireNonNull(algorithm);
        }

        public Binding(String recipient, String reference, Optional<String> algorithm) {
            this(recipient, Optional.of(reference), algorithm);
        }

        public static Binding model(String modelKey) {
            return new Binding(modelKey, Optional.empty(), Optional.empty());
        }

        @Override
        public String toString() {
            return "CredentialBinding";
        }
    }

    interface CredentialUseRequest {
        Purpose purpose();

        Binding binding();
    }

    record Use(Purpose purpose, Binding binding) implements CredentialUseRequest {
        public Use {
            Objects.requireNonNull(purpose);
            Objects.requireNonNull(binding);
            if (purpose == Purpose.SIGNING && binding.algorithm().isEmpty()) {
                throw new IllegalArgumentException("Signing credentials require an algorithm");
            }
        }
    }

    @FunctionalInterface
    interface CredentialConsumer {
        void use(char[] material);
    }

    enum CredentialUseResult {
        USED,
        UNAVAILABLE
    }

    static CredentialUseResult lend(char[] material, CredentialConsumer consumer) {
        try {
            consumer.use(material);
            return CredentialUseResult.USED;
        } catch (RuntimeException failure) {
            return CredentialUseResult.UNAVAILABLE;
        } finally {
            Arrays.fill(material, Character.MIN_VALUE);
        }
    }
}
