package org.libprunus.ai.wire;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.WIRE;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.RequestSyntax;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.text.Utf8;

public final class Header {

    private static final BoundRefusal FIELD_BYTE_LENGTH = BoundRefusal.byteLength(WIRE);
    private static final String NAME = "header name";
    private static final String VALUE = "header value";

    private final String name;
    private final String value;

    private Header(Builder builder) {
        name = BuilderLifecycle.require(builder.name, NAME, WIRE);
        value = BuilderLifecycle.require(builder.value, VALUE, WIRE);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds).headerFieldBytes());
    }

    @NotApi
    public String name() {
        return name;
    }

    @NotApi
    public String value() {
        return value;
    }

    void requirePublicRequestField(int fieldBytes) {
        requireFieldLength(name, NAME, fieldBytes);
        requireFieldLength(value, VALUE, fieldBytes);
        if (isOwnedRequestField(name)) {
            throw WIRE.invalid(RefusalRule.CONSTRAINT, "request header", "Request header is owned by transport");
        }
    }

    @NotApi
    public static boolean isOwnedRequestField(String name) {
        return RequestSyntax.isOwnedRequestField(name);
    }

    @NotApi
    public static void requireName(String name, int fieldBytes) {
        RequestSyntax.requireHeaderName(name, fieldBytes);
    }

    @NotApi
    public static void requireValue(String value, int fieldBytes) {
        requireFieldLength(value, VALUE, fieldBytes);
        if (!validValue(value)) {
            throw invalidField(value, VALUE, fieldBytes, "Invalid header value");
        }
    }

    private static void requireFieldLength(String field, String subject, int fieldBytes) {
        requireLength(field.length(), subject, fieldBytes, FIELD_BYTE_LENGTH);
    }

    private static IllegalArgumentException invalidField(String field, String subject, int fieldBytes, String message) {
        // A multibyte field can exceed the byte limit even when its character count fits.
        if (Utf8.checkWithin(field, fieldBytes) == Utf8.Refused.BYTE_LIMIT_EXCEEDED) {
            return FIELD_BYTE_LENGTH.exceeded(subject);
        }
        return WIRE.invalid(RefusalRule.INVALID_SYNTAX, subject, message);
    }

    private static boolean validValue(String value) {
        if (value.isEmpty()) {
            return true;
        }
        if (!fieldCharacter(value.charAt(0)) || !fieldCharacter(value.charAt(value.length() - 1))) {
            return false;
        }
        for (int index = 1; index < value.length() - 1; index++) {
            char character = value.charAt(index);
            if (!fieldCharacter(character) && character != ' ' && character != '\t') {
                return false;
            }
        }
        return true;
    }

    private static boolean fieldCharacter(char character) {
        return character >= '!' && character <= '~';
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof Header header && name.equals(header.name) && value.equals(header.value);
    }

    @Override
    public int hashCode() {
        return 31 * name.hashCode() + value.hashCode();
    }

    public static final class Builder {

        private final int headerFieldBytes;
        private @Nullable String name;
        private @Nullable String value;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder(int headerFieldBytes) {
            this.headerFieldBytes = headerFieldBytes;
        }

        public Builder name(String name) {
            requireName(BuilderLifecycle.require(name, NAME, WIRE), headerFieldBytes);
            this.name = name;
            return this;
        }

        public Builder value(String value) {
            requireValue(BuilderLifecycle.require(value, VALUE, WIRE), headerFieldBytes);
            this.value = value;
            return this;
        }

        public Header build() {
            lifecycle.consume(WIRE, "header");
            return new Header(this);
        }
    }
}
