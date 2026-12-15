package org.libprunus.core.text;

import org.libprunus.core.annotation.NotApi;

@NotApi
public final class HttpToken {

    private HttpToken() {}

    public static boolean isTokenCharacter(char character) {
        if ((character >= '0' && character <= '9')
                || (character >= 'A' && character <= 'Z')
                || (character >= 'a' && character <= 'z')) {
            return true;
        }
        return switch (character) {
            case '!', '#', '$', '%', '&', '\'', '*', '+', '-', '.', '^', '_', '`', '|', '~' -> true;
            default -> false;
        };
    }
}
