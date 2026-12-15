package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.TEXT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.core.text.Utf8;

final class RequestText {

    private static final String SUBJECT = "text";
    private static final BoundRefusal BYTE_LIMIT = BoundRefusal.byteLength(DEFAULT);

    private RequestText() {}

    static void requireWireText(String text, int maximumUtf16Units) {
        requireText(require(text, SUBJECT, DEFAULT), maximumUtf16Units, SUBJECT, TEXT);
    }

    static void requireUtf8WireText(String text, int maximumUtf8Bytes) {
        Utf8.Refused refusal = Utf8.checkWithin(require(text, SUBJECT, DEFAULT), maximumUtf8Bytes);
        if (refusal != null) {
            throw switch (refusal) {
                case MALFORMED_UTF16 -> TEXT.malformedText(SUBJECT);
                case BYTE_LIMIT_EXCEEDED -> BYTE_LIMIT.exceeded(SUBJECT);
            };
        }
    }
}
