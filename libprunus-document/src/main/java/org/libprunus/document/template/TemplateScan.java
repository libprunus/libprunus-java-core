package org.libprunus.document.template;

import java.util.List;

public sealed interface TemplateScan {
    record Scanned(List<TemplateSegment> segments) implements TemplateScan {
        public Scanned {
            segments = List.copyOf(segments);
        }
    }

    /**
     * A text with a lexical fault.
     *
     * @param reason what is wrong
     * @param offset where the faulty marker opens
     * @param before the segments scanned before the fault
     */
    record Malformed(TemplateRefusal reason, int offset, List<TemplateSegment> before) implements TemplateScan {
        public Malformed {
            before = List.copyOf(before);
        }
    }
}
