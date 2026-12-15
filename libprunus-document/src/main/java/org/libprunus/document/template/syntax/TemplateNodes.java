package org.libprunus.document.template.syntax;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.TemplatePosition;

public final class TemplateNodes {
    private TemplateNodes() {}

    static TemplateInspection.@Nullable Misplaced misplaced(String source, List<TemplateSegment> segments) {
        TemplateCursor cursor = new TemplateCursor(source);
        int line = 0;
        int listCount = 0;
        TemplatePosition boundary = null;
        for (var segment : segments) {
            if (!(segment instanceof TemplateSegment.Marker marker)) continue;
            TemplatePosition position = cursor.at(marker.start());
            if (position.line() != line) {
                if (listCount > 0 && boundary != null) return overlap(boundary);
                line = position.line();
                listCount = 0;
                boundary = null;
            }
            switch (marker.kind()) {
                case SCALAR_LIST -> {
                    if (++listCount == 2) {
                        return new TemplateInspection.Misplaced(
                                TemplatePlacementRefusal.MULTIPLE_LIST_MARKERS, position);
                    }
                }
                case PART_START, PART_END -> {
                    if (boundary == null) boundary = position;
                }
                case TEXT -> {}
            }
        }
        return listCount > 0 && boundary != null ? overlap(boundary) : null;
    }

    private static TemplateInspection.Misplaced overlap(TemplatePosition position) {
        return new TemplateInspection.Misplaced(TemplatePlacementRefusal.OVERLAPPING_PROTOTYPES, position);
    }

    public static List<TemplateNode> of(String source, List<TemplateSegment> segments) {
        List<TemplateNode> roots = new ArrayList<>();
        List<TemplateNode> scope = roots;
        List<TemplateNode> line = new ArrayList<>();
        String listName = null;
        for (int index = 0; index < segments.size(); index++) {
            switch (segments.get(index)) {
                case TemplateSegment.Literal literal -> {
                    int head = index > 0 ? trailing(source, (TemplateSegment.Marker) segments.get(index - 1)) : 0;
                    int tail = index + 1 < segments.size()
                            ? leading(source, (TemplateSegment.Marker) segments.get(index + 1))
                            : 0;
                    String kept = literal.text().substring(head, literal.text().length() - tail);
                    int firstBreak = breakAfter(kept, 0);
                    if (firstBreak < 0) {
                        add(line, kept);
                        continue;
                    }
                    add(line, kept.substring(0, firstBreak));
                    flush(scope, line, listName, false);
                    line = new ArrayList<>();
                    listName = null;
                    int lastBreak = Math.max(kept.lastIndexOf('\r'), kept.lastIndexOf('\n')) + 1;
                    add(scope, kept.substring(firstBreak, lastBreak));
                    add(line, kept.substring(lastBreak));
                }
                case TemplateSegment.Marker marker -> {
                    switch (marker.kind()) {
                        case TEXT, SCALAR_LIST -> {
                            line.add(new TemplateNode.Field(marker.name(), marker.start()));
                            if (marker.kind() == TemplateSegment.Kind.SCALAR_LIST) listName = marker.name();
                        }
                        case PART_START -> {
                            flush(scope, line, null, false);
                            line = new ArrayList<>();
                            scope = new ArrayList<>();
                            roots.add(new TemplateNode.Repeat(marker.name(), marker.start(), scope));
                        }
                        case PART_END -> {
                            flush(scope, line, null, false);
                            line = new ArrayList<>();
                            scope = roots;
                        }
                    }
                }
            }
        }
        flush(scope, line, listName, true);
        return roots;
    }

    private static int breakAfter(String text, int start) {
        for (int index = start; index < text.length(); index++) {
            int length = TemplateLines.breakLength(text, index);
            if (length > 0) return index + length;
        }
        return -1;
    }

    private static void add(List<TemplateNode> nodes, String text) {
        if (text.isEmpty()) return;
        if (!nodes.isEmpty() && nodes.getLast() instanceof TemplateNode.Literal previous) {
            nodes.set(nodes.size() - 1, new TemplateNode.Literal(previous.text() + text));
        } else nodes.add(new TemplateNode.Literal(text));
    }

    private static void flush(
            List<TemplateNode> scope, List<TemplateNode> line, @Nullable String name, boolean finalLine) {
        if (name == null) {
            for (var node : line) {
                if (node instanceof TemplateNode.Literal literal) add(scope, literal.text());
                else scope.add(node);
            }
        } else scope.add(new TemplateNode.ListPrototype(name, List.copyOf(line), finalLine));
    }

    private static int leading(String source, TemplateSegment.Marker marker) {
        return standalone(source, marker) ? TemplateLines.indentationBefore(source, marker.start()) : 0;
    }

    private static int trailing(String source, TemplateSegment.Marker marker) {
        return standalone(source, marker) ? TemplateLines.trailingBreakAfter(source, marker.end()) : 0;
    }

    private static boolean standalone(String source, TemplateSegment.Marker marker) {
        return (marker.kind() == TemplateSegment.Kind.PART_START || marker.kind() == TemplateSegment.Kind.PART_END)
                && TemplateLines.indentationBefore(source, marker.start()) >= 0
                && TemplateLines.trailingBreakAfter(source, marker.end()) >= 0;
    }
}
