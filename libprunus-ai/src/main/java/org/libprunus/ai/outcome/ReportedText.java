package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.Validation.OUTCOME;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.diagnostic.TextValidation.TextRefusals;

final class ReportedText {

    private static final TextRefusals TEXT_REFUSALS = TextRefusals.subjectDerived(OUTCOME::invalid);

    private ReportedText() {}

    static void require(@Nullable String text, String subject) {
        String required = BuilderLifecycle.require(text, subject, OUTCOME);
        requireText(required, MAXIMUM_TEXT_UTF16_UNITS, subject, TEXT_REFUSALS);
    }
}
