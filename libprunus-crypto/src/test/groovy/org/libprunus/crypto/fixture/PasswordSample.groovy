package org.libprunus.crypto.fixture

import groovy.transform.CompileStatic
import org.libprunus.crypto.PasswordGenerator
import org.libprunus.crypto.SecretText

@CompileStatic
final class PasswordSample {

    static BitSet observedCharacters(PasswordGenerator generator, int count) {
        def observed = new BitSet()
        SecretText.Reveal<Void, RuntimeException> collectCharacters = { char[] characters ->
            for (char character : characters) {
                observed.set((int) character)
            }
            null
        }
        for (int sample = 0; sample < count; sample++) {
            try (SecretText password = generator.generate()) {
                password.reveal(collectCharacters)
            }
        }
        observed
    }
}
