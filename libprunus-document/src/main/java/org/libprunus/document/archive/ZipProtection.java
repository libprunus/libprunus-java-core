package org.libprunus.document.archive;

import java.util.Objects;

public sealed interface ZipProtection {
    record None() implements ZipProtection {}

    record Password(ZipEncryption encryption, char[] password) implements ZipProtection {
        public Password {
            Objects.requireNonNull(encryption, "encryption");
            Objects.requireNonNull(password, "password");
        }

        @Override
        public String toString() {
            return "Password[redacted]";
        }
    }
}
