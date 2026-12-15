package org.libprunus.document.text.report;

import java.util.Optional;
import org.libprunus.document.rendering.MarkdownRefusal;
import org.libprunus.document.template.syntax.ValuePosition;

public record ReportMarkdownRefusal(
        MarkdownRefusal reason, int sectionOrdinal, Optional<ValuePosition> valuePosition) {}
