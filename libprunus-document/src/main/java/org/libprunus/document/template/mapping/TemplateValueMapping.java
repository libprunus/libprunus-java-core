package org.libprunus.document.template.mapping;

import java.util.Map;
import java.util.Optional;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.template.syntax.ValuePosition;

public sealed interface TemplateValueMapping {
    final class Mapped implements TemplateValueMapping {
        private final TemplateValues values;
        private final Map<ValuePosition, ValuePosition> governing;

        Mapped(TemplateValues values, Map<ValuePosition, ValuePosition> governing) {
            this.values = values;
            this.governing = Map.copyOf(governing);
        }

        public TemplateValues values() {
            return values;
        }

        public Optional<ValuePosition> governingIntent(ValuePosition actualValue) {
            return Optional.ofNullable(governing.get(actualValue));
        }
    }

    record Rejected(TemplateValueMatching.Mismatch mismatch) implements TemplateValueMapping {}
}
