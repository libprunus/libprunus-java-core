package org.libprunus.document.text.output;

import org.libprunus.document.text.preparation.TextPreparationAllowance;
import org.libprunus.document.text.report.ReportMarkdownRefusal;

sealed interface TextPreparation {
    record Ready(PreparedText prepared) implements TextPreparation {}

    record Refused(TextFill.Failure failure) implements TextPreparation {}

    record TemplateMisplaced() implements TextPreparation {}

    record ReportRefused(ReportMarkdownRefusal refusal) implements TextPreparation {}

    record Limited(
            TextPreparationAllowance.Counter counter,
            java.util.Optional<org.libprunus.document.template.TemplatePosition> repeat)
            implements TextPreparation {
        Limited(TextPreparationAllowance.Counter counter) {
            this(counter, java.util.Optional.empty());
        }
    }
}
