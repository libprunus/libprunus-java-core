package org.libprunus.document.template;

import java.util.ArrayList;
import java.util.List;

final class TemplateNodes {
    private final String text;
    private final List<TemplateSegment> segments;

    private TemplateNodes(String text, List<TemplateSegment> segments) {
        this.text = text;
        this.segments = segments;
    }

    static List<TemplateNode> of(String text, List<TemplateSegment> segments) {
        return new TemplateNodes(text, segments).build();
    }

    private List<TemplateNode> build() {
        List<TemplateNode> nodes = new ArrayList<>();
        List<TemplateNode> current = nodes;
        for (int index = 0; index < segments.size(); index++) {
            switch (segments.get(index)) {
                case TemplateSegment.Literal literal -> addLiteral(current, index, literal);
                case TemplateSegment.Marker marker -> current = enter(marker, nodes, current);
            }
        }
        return nodes;
    }

    private static List<TemplateNode> enter(
            TemplateSegment.Marker marker, List<TemplateNode> nodes, List<TemplateNode> current) {
        return switch (marker.kind()) {
            case TEXT -> {
                current.add(new TemplateNode.Field(marker.name()));
                yield current;
            }
            case PART_START -> {
                List<TemplateNode> inner = new ArrayList<>();
                nodes.add(new TemplateNode.Repeat(marker.name(), inner));
                yield inner;
            }
            case PART_END -> nodes;
        };
    }

    private void addLiteral(List<TemplateNode> current, int index, TemplateSegment.Literal literal) {
        String literalText = literal.text();
        int head = index > 0 ? trailingTrimAfter((TemplateSegment.Marker) segments.get(index - 1)) : 0;
        int tail = index + 1 < segments.size()
                ? indentationTrimBefore((TemplateSegment.Marker) segments.get(index + 1))
                : 0;
        String kept = literalText.substring(head, literalText.length() - tail);
        if (!kept.isEmpty()) {
            current.add(new TemplateNode.Literal(kept));
        }
    }

    private int trailingTrimAfter(TemplateSegment.Marker previous) {
        return isStandalonePartMarker(previous) ? TemplateLines.trailingBreakAfter(text, previous.end()) : 0;
    }

    private int indentationTrimBefore(TemplateSegment.Marker next) {
        return isStandalonePartMarker(next) ? TemplateLines.indentationBefore(text, next.start()) : 0;
    }

    private boolean isStandalonePartMarker(TemplateSegment.Marker marker) {
        return (marker.kind() == TemplateSegment.Kind.PART_START || marker.kind() == TemplateSegment.Kind.PART_END)
                && TemplateLines.indentationBefore(text, marker.start()) >= 0
                && TemplateLines.trailingBreakAfter(text, marker.end()) >= 0;
    }
}
