package org.libprunus.document.template;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

final class TemplateParser {
    private TemplateParser() {}

    sealed interface Parsed {
        record Declared(List<TemplateField> fields, List<TemplateSegment> segments) implements Parsed {}

        record Refused(TemplateInspection.Refused refusal) implements Parsed {}
    }

    static Parsed parse(String text) {
        List<TemplateSegment> segments = new ArrayList<>();
        TemplateScan.Malformed malformed = TemplateSyntax.scanInto(text, segments);
        TemplateDeclaration declaration = TemplateDeclaration.create();
        int openPartStart = 0;
        for (TemplateSegment segment : segments) {
            if (segment instanceof TemplateSegment.Marker marker) {
                Optional<TemplateDeclaration.Refusal> refusal = declaration.add(marker);
                if (refusal.isPresent()) {
                    return refused(text, refusal.get(), marker.start());
                }
                if (marker.kind() == TemplateSegment.Kind.PART_START) {
                    openPartStart = marker.start();
                }
            }
        }
        if (malformed != null) {
            return refused(text, TemplateDeclaration.Refusal.lexical(malformed.reason()), malformed.offset());
        }
        Optional<TemplateDeclaration.Refusal> unclosed = declaration.finish();
        if (unclosed.isPresent()) {
            return refused(text, unclosed.get(), openPartStart);
        }
        return new Parsed.Declared(declaration.fields(), segments);
    }

    private static Parsed refused(String text, TemplateDeclaration.Refusal refusal, int offset) {
        TemplatePosition position = new TemplateCursor(text).at(offset);
        return new Parsed.Refused(
                new TemplateInspection.Refused(refusal.reason(), refusal.marker(), position.line(), position.column()));
    }
}
