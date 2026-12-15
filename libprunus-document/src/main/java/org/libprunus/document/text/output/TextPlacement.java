package org.libprunus.document.text.output;

import org.libprunus.document.template.TemplatePosition;

sealed interface TextPlacement {
    TemplatePosition position();

    record TemplateSlot(TemplatePosition position) implements TextPlacement {}

    record ReportSection(int sectionOrdinal, TemplatePosition position) implements TextPlacement {}
}
