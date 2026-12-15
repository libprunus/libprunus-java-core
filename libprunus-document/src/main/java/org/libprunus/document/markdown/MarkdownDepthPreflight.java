package org.libprunus.document.markdown;

import org.libprunus.document.rendering.MarkdownRefusal;

sealed interface MarkdownDepthPreflight {
    record Within() implements MarkdownDepthPreflight {}

    record InspectInline() implements MarkdownDepthPreflight {}

    record Refused(MarkdownRefusal reason) implements MarkdownDepthPreflight {
        public Refused {
            if (reason != MarkdownRefusal.NESTING_LIMIT) {
                throw new IllegalArgumentException("Invalid depth preflight refusal reason");
            }
        }
    }
}
