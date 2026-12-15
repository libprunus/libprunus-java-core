package org.libprunus.ai.logging;

import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.text.Utf8;

public enum RefusalRule {
    ACTIVE_DOMAIN_COVERAGE("active domain coverage"),
    ACTIVE_MODE("active mode"),
    AUTHORITY_FAILURE("authority failure"),
    BINDING("binding"),
    BINDING_CONFLICT("binding conflict"),
    BLANK_FIELD("blank field"),
    BUILDER_LIFECYCLE("builder lifecycle"),
    CANCELLATION("cancellation"),
    CAPACITY("capacity"),
    CONFLICT("conflict"),
    CONSISTENCY("consistency"),
    CONSTRAINT("constraint"),
    CONTAINER_FORMAT("container format"),
    CURRENCY("currency"),
    DUPLICATE("duplicate"),
    DUPLICATE_FIELDS("duplicate fields"),
    END("end"),
    FAILED("failed"),
    FINITE("finite"),
    FORMAT("format"),
    GENERATION("generation"),
    INCREMENT("increment"),
    INTERLEAVED_REPEATED_FIELD("interleaved repeated field"),
    INVALID_CHARACTER_BOUNDARY("invalid character boundary"),
    INVALID_INPUT("invalid input"),
    INVALID_SEQUENCE("invalid sequence"),
    INVALID_SYNTAX("invalid syntax"),
    LIMIT_EXCEEDED("limit exceeded"),
    LITERAL_SYNTAX("literal syntax"),
    MALFORMED_FIELD("malformed field"),
    MISSING_AUTHORITY_RESULT("missing authority result"),
    NANOSECOND_RANGE("nanosecond range"),
    NONEMPTY("nonempty"),
    NONEMPTY_WELL_FORMED_TEXT("nonempty well-formed text"),
    NONNEGATIVE("nonnegative"),
    NOT_CONFIGURED("not configured"),
    OCCUPANCY("occupancy"),
    OPERATION("operation"),
    ORIGINAL_RESERVATION("original reservation"),
    ORIGINAL_SLOT_PROOF("original slot proof"),
    OVERFLOW("overflow"),
    PAIR("pair"),
    PHYSICAL_SLOT("physical slot"),
    PHYSICAL_SLOT_MISMATCH("physical slot mismatch"),
    POSITIVE("positive"),
    RANGE("range"),
    RECOVERY_REQUIRED("recovery required"),
    REGISTRATION("registration"),
    RELEASE_DELIVERY_FAILED("release delivery failed"),
    REQUIRED("required"),
    REQUIRED_ENTRY_MISSING("required entry missing"),
    RESERVATION_MISMATCH("reservation mismatch"),
    SCHEME("scheme"),
    SOURCE("source"),
    TERMINAL_DELIVERY_FAILED("terminal delivery failed"),
    UNPAIRED_SURROGATE("unpaired surrogate"),
    UNREGISTERED_PHYSICAL_SLOT("unregistered physical slot"),
    UTF16_LENGTH_LIMIT("UTF-16 length limit"),
    WINDOW("window");

    private final String label;

    RefusalRule(String label) {
        this.label = label;
    }

    @NotApi
    public static RefusalRule fromUtf8(Utf8.Refused refusal) {
        return switch (refusal) {
            case BYTE_LIMIT_EXCEEDED -> LIMIT_EXCEEDED;
            case MALFORMED_UTF16 -> UNPAIRED_SURROGATE;
        };
    }

    String label() {
        return label;
    }
}
