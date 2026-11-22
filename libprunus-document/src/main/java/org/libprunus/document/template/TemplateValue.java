package org.libprunus.document.template;

import java.util.List;
import java.util.Objects;

public sealed interface TemplateValue {
    record Text(String text) implements TemplateValue {
        public Text {
            Objects.requireNonNull(text);
        }
    }

    record Markdown(String markdown) implements TemplateValue {
        public Markdown {
            Objects.requireNonNull(markdown);
        }
    }

    record Part(List<TemplateValues> items) implements TemplateValue {
        public Part {
            items = List.copyOf(items);
        }
    }
}
