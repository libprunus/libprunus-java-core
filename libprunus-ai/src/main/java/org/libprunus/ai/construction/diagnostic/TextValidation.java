package org.libprunus.ai.construction.diagnostic;

import static org.libprunus.ai.construction.diagnostic.RefusalMessage.DEFAULT_REFUSAL;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.NONEMPTY_SUFFIX;

import org.libprunus.ai.construction.diagnostic.RefusalMessage.FixedMessage;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.Refusal;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.SubjectDerived;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.text.Utf8;

public final class TextValidation {

    public static final TextRefusals TEXT = TextRefusals.subjectDerived(DEFAULT_REFUSAL);

    private TextValidation() {}

    public static void requireText(String text, int maximum, String subject, TextRefusals refusals) {
        if (text.length() > maximum) {
            throw refusals.refusal.invalid(
                    RefusalRule.UTF16_LENGTH_LIMIT,
                    subject,
                    refusals.length.forSubject(subject, " exceeds the UTF-16 length limit"));
        }
        if (!Utf8.isWellFormed(text)) {
            throw refusals.malformedText(subject);
        }
        if (text.isEmpty() && refusals.empty instanceof TextViolation refusal) {
            throw refusals.refusal.invalid(
                    refusal.rule(), subject, refusal.message().forSubject(subject, NONEMPTY_SUFFIX));
        }
    }

    private sealed interface EmptyText permits EmptyText.Allowed, TextViolation {
        enum Allowed implements EmptyText {
            INSTANCE
        }
    }

    private record TextViolation(RefusalRule rule, RefusalMessage message) implements EmptyText {}

    public static final class TextRefusals {

        private final Refusal refusal;
        private final RefusalMessage length;
        private static final TextViolation MALFORMED_TEXT =
                new TextViolation(RefusalRule.UNPAIRED_SURROGATE, SubjectDerived.INSTANCE);

        private final TextViolation malformed;
        private final EmptyText empty;

        private TextRefusals(Refusal refusal, RefusalMessage length, TextViolation malformed, EmptyText empty) {
            this.refusal = refusal;
            this.length = length;
            this.malformed = malformed;
            this.empty = empty;
        }

        public static TextRefusals identifier(Refusal refusal, String message) {
            FixedMessage fixed = new FixedMessage(message);
            TextViolation violation = new TextViolation(RefusalRule.NONEMPTY_WELL_FORMED_TEXT, fixed);
            return new TextRefusals(refusal, fixed, violation, violation);
        }

        public static TextRefusals subjectDerived(Refusal refusal) {
            return subjectDerived(refusal, EmptyText.Allowed.INSTANCE);
        }

        private static TextRefusals subjectDerived(Refusal refusal, EmptyText empty) {
            return new TextRefusals(refusal, SubjectDerived.INSTANCE, MALFORMED_TEXT, empty);
        }

        public static TextRefusals withLengthAndEmptyMessage(Refusal refusal, RefusalRule emptyRule, String message) {
            FixedMessage fixed = new FixedMessage(message);
            return new TextRefusals(refusal, fixed, MALFORMED_TEXT, new TextViolation(emptyRule, fixed));
        }

        public static TextRefusals withMessage(Refusal refusal, String message) {
            FixedMessage fixed = new FixedMessage(message);
            return new TextRefusals(
                    refusal,
                    fixed,
                    new TextViolation(RefusalRule.UNPAIRED_SURROGATE, fixed),
                    EmptyText.Allowed.INSTANCE);
        }

        public IllegalArgumentException malformedText(String subject) {
            return refusal.invalid(
                    malformed.rule(),
                    subject,
                    malformed.message().forSubject(subject, " contains an unpaired surrogate"));
        }
    }
}
