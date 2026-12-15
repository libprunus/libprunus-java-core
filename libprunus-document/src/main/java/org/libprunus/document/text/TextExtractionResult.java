package org.libprunus.document.text;

import java.util.List;
import java.util.Objects;

public sealed interface TextExtractionResult {
    record Page(int from, int to) {}

    record Extracted(String text, List<Page> pages, List<Integer> flaggedCodePoints) implements TextExtractionResult {
        public Extracted(String text) {
            this(text, List.of(), List.of());
        }

        public Extracted {
            Objects.requireNonNull(text);
            pages = List.copyOf(pages);
            flaggedCodePoints = List.copyOf(flaggedCodePoints);
        }
    }

    record Refused(TextExtractionRefusal reason) implements TextExtractionResult {
        public Refused {
            Objects.requireNonNull(reason);
        }
    }

    record Cancelled() implements TextExtractionResult {}
}
