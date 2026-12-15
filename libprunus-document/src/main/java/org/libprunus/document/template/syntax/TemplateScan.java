package org.libprunus.document.template.syntax;

import java.util.List;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateRefusal;

public sealed interface TemplateScan {
    Escapes escapes();

    record Escape(int start) {
        public int endExclusive() {
            return start + TemplateScanner.ESCAPED_OPENING_LENGTH;
        }
    }

    record Escapes(List<Escape> intervals) {
        public Escapes {
            intervals = List.copyOf(intervals);
        }
    }

    record Scanned(List<TemplateSegment> segments, Escapes escapes) implements TemplateScan {
        public Scanned {
            segments = List.copyOf(segments);
        }

        public Scanned(List<TemplateSegment> segments) {
            this(segments, new Escapes(List.of()));
        }
    }

    record Malformed(TemplateRefusal reason, int offset, List<TemplateSegment> before, Escapes escapes)
            implements TemplateScan {
        public Malformed {
            before = List.copyOf(before);
        }

        public Malformed(TemplateRefusal reason, int offset, List<TemplateSegment> before) {
            this(reason, offset, before, new Escapes(List.of()));
        }

        public RefusedMarker marker() {
            return new RefusedMarker.Unnamed();
        }
    }

    record Limited(List<TemplateSegment> before, Escapes escapes) implements TemplateScan {
        public Limited {
            before = List.copyOf(before);
        }
    }
}
