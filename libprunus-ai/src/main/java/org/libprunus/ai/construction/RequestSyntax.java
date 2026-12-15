package org.libprunus.ai.construction;

import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.WIRE;

import java.util.Locale;
import java.util.regex.Pattern;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.text.HttpToken;
import org.libprunus.core.text.Utf8;

@NotApi
public final class RequestSyntax {
    private static final BoundRefusal FIELD_BYTE_LENGTH = BoundRefusal.byteLength(WIRE);
    private static final String NAME = "header name";
    private static final Pattern DOT_SEGMENT = Pattern.compile("(?:^|/)(?:[.]|%2[eE]){1,2}(?=/|$)");

    private RequestSyntax() {}

    public static void requireHeaderName(String name, int fieldBytes) {
        requireLength(name.length(), NAME, fieldBytes, FIELD_BYTE_LENGTH);
        if (validName(name)) {
            return;
        }
        if (Utf8.checkWithin(name, fieldBytes) == Utf8.Refused.BYTE_LIMIT_EXCEEDED) {
            throw FIELD_BYTE_LENGTH.exceeded(NAME);
        }
        throw WIRE.invalid(RefusalRule.INVALID_SYNTAX, NAME, "Invalid header name");
    }

    public static boolean isOwnedRequestField(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "authorization",
                    "x-api-key",
                    "proxy-authorization",
                    "traceparent",
                    "tracestate",
                    "baggage",
                    "host",
                    "connection",
                    "proxy-connection",
                    "content-length",
                    "transfer-encoding",
                    "te",
                    "trailer",
                    "upgrade",
                    "expect",
                    "accept-encoding",
                    "cookie" -> true;
            default -> false;
        };
    }

    public static boolean hasDotSegment(String target) {
        int query = target.indexOf('?');
        int end = query < 0 ? target.length() : query;
        return DOT_SEGMENT.matcher(target).region(0, end).find();
    }

    private static boolean validName(String name) {
        for (int index = 0; index < name.length(); index++) {
            if (!HttpToken.isTokenCharacter(name.charAt(index))) {
                return false;
            }
        }
        return !name.isEmpty();
    }
}
