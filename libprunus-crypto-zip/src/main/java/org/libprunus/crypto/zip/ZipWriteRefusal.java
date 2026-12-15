package org.libprunus.crypto.zip;

import java.lang.System.Logger;
import java.util.Locale;

enum ZipWriteRefusal {
    ENTRY_NAME_EMPTY_SEGMENT,
    ENTRY_NAME_BACKSLASH,
    ENTRY_NAME_DRIVE_LETTER,
    ENTRY_NAME_UNICODE,
    ENTRY_NAME_UTF8_LENGTH,
    AES_PASSWORD_UNICODE,
    AES_PASSWORD_UTF8_CAPACITY,
    ZIP_CRYPTO_PASSWORD_ASCII,
    DOS_TIME,
    WRITER_STATE;

    enum Operation {
        OPEN,
        ADD;

        private final String label = name().toLowerCase(Locale.ROOT);
    }

    private static final Logger LOGGER = System.getLogger(ZipWriteRefusal.class.getPackageName());

    IllegalArgumentException exception(Operation operation, String message) {
        return exception(this, operation, message);
    }

    static IllegalArgumentException exception(Enum<?> rule, Operation operation, String message) {
        log(rule, operation);
        boolean aboutPassword = rule == ZipWriterRule.NONEMPTY_PASSWORD
                || rule == AES_PASSWORD_UNICODE
                || rule == AES_PASSWORD_UTF8_CAPACITY
                || rule == ZIP_CRYPTO_PASSWORD_ASCII;
        return new EncryptedZipWriter.Refused(message, aboutPassword);
    }

    void log(Operation operation) {
        log(this, operation);
    }

    private static void log(Enum<?> rule, Operation operation) {
        if (LOGGER.isLoggable(Logger.Level.DEBUG)) {
            String label = rule.name().toLowerCase(Locale.ROOT).replace('_', '-');
            LOGGER.log(Logger.Level.DEBUG, "ZIP write refused: rule=" + label + " operation=" + operation.label);
        }
    }
}
