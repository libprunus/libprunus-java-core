package org.libprunus.document.template;

import java.util.List;
import org.jspecify.annotations.Nullable;

public final class TextTemplates {
    private TextTemplates() {}

    public static TemplateInspection inspect(String template) {
        requireGiven(template);
        return switch (TemplateParser.parse(template)) {
            case TemplateParser.Parsed.Declared declared -> new TemplateInspection.Declared(placed(template, declared));
            case TemplateParser.Parsed.Refused(TemplateInspection.Refused refused) -> refused;
        };
    }

    public static TextFill fill(String template, TemplateValues values, TextLimits limits) {
        requireGiven(template);
        requireGiven(values);
        requireGiven(limits);
        return switch (TemplateParser.parse(template)) {
            case TemplateParser.Parsed.Declared declared ->
                values.mismatchAgainst(declared.fields())
                        .<TextFill>map(mismatch -> new TextFill.Unfilled(mismatch.reason(), mismatch.value()))
                        .orElseGet(() -> rendered(TemplateNodes.of(template, declared.segments()), values, limits));
            case TemplateParser.Parsed.Refused(TemplateInspection.Refused refused) ->
                new TextFill.Refused(refused.reason(), refused.marker(), refused.line(), refused.column());
        };
    }

    private static TextFill rendered(List<TemplateNode> nodes, TemplateValues values, TextLimits limits) {
        return TemplateRenderer.fits(nodes, values, limits.maximumOutputBytes())
                ? new TextFill.Filled(TemplateRenderer.render(nodes, values))
                : new TextFill.TooLarge();
    }

    private static List<PlacedField<TemplatePosition>> placed(
            String template, TemplateParser.Parsed.Declared declared) {
        FieldPlaces<TemplatePosition> places = new FieldPlaces<>();
        TemplateCursor cursor = new TemplateCursor(template);
        for (TemplateSegment segment : declared.segments()) {
            if (segment instanceof TemplateSegment.Marker marker) {
                places.add(marker, cursor.at(marker.start()));
            }
        }
        return places.place(declared.fields());
    }

    private static void requireGiven(@Nullable Object argument) {
        if (argument == null) {
            throw new IllegalArgumentException("Every argument is required");
        }
    }
}
