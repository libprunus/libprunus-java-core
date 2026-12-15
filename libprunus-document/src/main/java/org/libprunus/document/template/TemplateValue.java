package org.libprunus.document.template;

import java.util.List;
import java.util.Objects;
import org.libprunus.core.annotation.NotApi;

@NotApi
public sealed interface TemplateValue {
    @NotApi
    sealed interface Scalar extends TemplateValue permits Text, Markdown, Scalar.Hidden {
        @NotApi
        record Hidden() implements Scalar {}
    }

    @NotApi
    record ScalarList(List<Scalar> items) implements TemplateValue {
        public ScalarList {
            items = List.copyOf(items);
        }
    }

    @NotApi
    record Text(String text) implements Scalar {
        public Text {
            Objects.requireNonNull(text);
        }
    }

    @NotApi
    record Markdown(String markdown) implements Scalar {
        public Markdown {
            Objects.requireNonNull(markdown);
        }
    }

    @NotApi
    record Part(List<TemplateValues> items) implements TemplateValue {
        public Part {
            items = List.copyOf(items);
        }
    }
}
