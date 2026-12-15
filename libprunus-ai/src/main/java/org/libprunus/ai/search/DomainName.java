package org.libprunus.ai.search;

import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public record DomainName(String ascii) {

    private static final BoundRefusal WIRE_OCTETS =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Domain name exceeds the wire length limit");
    private static final String INVALID_LABEL_LENGTH = "Domain name contains a label of invalid length";

    private static final BoundRefusal LABEL_OCTETS =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.INVALID_INPUT, INVALID_LABEL_LENGTH);

    private static final int MAXIMUM_LABEL_OCTETS = 63;
    private static final int MAXIMUM_WIRE_OCTETS = 255;
    private static final int ROOT_OCTETS = 1;
    private static final int LABEL_LENGTH_OCTETS = 1;

    public DomainName {
        BuilderLifecycle.require(ascii, "domain name", DEFAULT);
        // Each dot becomes a label length octet. The first label length and root add two octets.
        requireLength(
                ascii.length(), "domain name", MAXIMUM_WIRE_OCTETS - LABEL_LENGTH_OCTETS - ROOT_OCTETS, WIRE_OCTETS);

        int labelStart = 0;
        for (int index = 0; index < ascii.length(); index++) {
            char character = ascii.charAt(index);
            if (character == '.') {
                requireLabel(ascii, labelStart, index);
                labelStart = index + 1;
            } else if (character != '-' && !isLowercaseLetterOrDigit(character)) {
                throw RuleRefusal.refused(
                        RefusalRule.INVALID_INPUT,
                        "domain name",
                        new IllegalArgumentException("Domain name contains an invalid character"));
            }
        }
        requireLabel(ascii, labelStart, ascii.length());
    }

    private static void requireLabel(String ascii, int start, int end) {
        int length = end - start;
        DEFAULT.requireCondition(length != 0, "domain label", RefusalRule.INVALID_INPUT, INVALID_LABEL_LENGTH);
        requireLength(length, "domain label", MAXIMUM_LABEL_OCTETS, LABEL_OCTETS);
        if (ascii.charAt(start) == '-' || ascii.charAt(end - 1) == '-') {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "domain label",
                    new IllegalArgumentException("Domain label starts or ends with a hyphen"));
        }
    }

    private static boolean isLowercaseLetterOrDigit(char character) {
        return (character >= 'a' && character <= 'z') || (character >= '0' && character <= '9');
    }
}
