package org.libprunus.document.template.syntax;

import java.util.List;
import java.util.Optional;
import org.libprunus.document.rendering.RenderingBudgets;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.TemplatePosition;

public final class TemplateParser {
    public static final int MAXIMUM_SOURCE_CHARACTERS = RenderingBudgets.DEFAULT.templateCharacters();
    public static final int MAXIMUM_MARKERS = RenderingBudgets.DEFAULT.markers();

    private TemplateParser() {}

    public sealed interface Parsed {
        record Declared(List<TemplateField> fields, List<TemplateSegment> segments) implements Parsed {}

        record Limited(TemplateLimit limit) implements Parsed {}

        record Misplaced(TemplateInspection.Misplaced refusal) implements Parsed {}

        record Refused(TemplateInspection.Refused refusal) implements Parsed {}
    }

    public static Parsed parse(String text) {
        return parse(text, TemplateSyntax.SCALAR_LIST);
    }

    public static Parsed parse(String text, TemplateSyntax syntax) {
        return parse(text, syntax, RenderingBudgets.DEFAULT);
    }

    public static Parsed parse(String text, TemplateSyntax syntax, RenderingBudgets budgets) {
        if (text.length() > budgets.templateCharacters()) {
            return new Parsed.Limited(TemplateLimit.TEMPLATE_CHARACTERS);
        }
        TemplateScan scan = TemplateScanner.scan(text, syntax, new TemplateScanner.MarkerBudget(budgets.markers()));
        List<TemplateSegment> segments = switch (scan) {
            case TemplateScan.Scanned scanned -> scanned.segments();
            case TemplateScan.Malformed malformed -> malformed.before();
            case TemplateScan.Limited limited -> limited.before();
        };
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
        if (scan instanceof TemplateScan.Malformed malformed) {
            return refused(text, TemplateDeclaration.Refusal.lexical(malformed.reason()), malformed.offset());
        }
        if (scan instanceof TemplateScan.Limited) {
            return new Parsed.Limited(TemplateLimit.TEMPLATE_STRUCTURE);
        }
        Optional<TemplateDeclaration.Refusal> unclosed = declaration.finish();
        if (unclosed.isPresent()) {
            return refused(text, unclosed.get(), openPartStart);
        }
        var misplaced = TemplateNodes.misplaced(text, segments);
        if (misplaced != null) {
            return new Parsed.Misplaced(misplaced);
        }
        return new Parsed.Declared(declaration.fields(), segments);
    }

    private static Parsed refused(String text, TemplateDeclaration.Refusal refusal, int offset) {
        TemplatePosition position = new TemplateCursor(text).at(offset);
        return new Parsed.Refused(
                new TemplateInspection.Refused(refusal.reason(), refusal.marker(), position.line(), position.column()));
    }
}
