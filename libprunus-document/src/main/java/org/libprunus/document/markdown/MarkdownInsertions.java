package org.libprunus.document.markdown;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal;

@MarkdownInternal
public final class MarkdownInsertions {
    private MarkdownInsertions() {}

    public static Result locate(MarkdownTree template, List<Slot> slots) {
        var location = new Location(template, slots.iterator());
        location.visit(template.root(), Position.INLINE, null);
        if (location.current != null) {
            DocumentRefusal.POSITION.log(DocumentRefusal.Stage.LOCATE);
            return new Result.Misplaced(location.current.ordinal);
        }
        return new Result.Located(new LocatedPositions(location.positions));
    }

    public static final class Slot {
        private final int ordinal;
        private final int start;
        private final int endExclusive;

        private Slot(Builder builder) {
            ordinal = builder.ordinal;
            start = builder.start;
            endExclusive = builder.endExclusive;
        }

        public static Builder builder() {
            return new Builder();
        }

        private boolean follows(Slot previous) {
            return ordinal > previous.ordinal && start >= previous.endExclusive;
        }

        public static final class Builder {
            private int ordinal;
            private int start;
            private int endExclusive;

            private Builder() {}

            public Builder ordinal(int ordinal) {
                this.ordinal = ordinal;
                return this;
            }

            public Builder start(int offset) {
                start = offset;
                return this;
            }

            public Builder endExclusive(int offset) {
                endExclusive = offset;
                return this;
            }

            public Slot build() {
                return new Slot(this);
            }
        }
    }

    public enum Position {
        INLINE,
        BLOCK,
        LINK_LABEL,
        TABLE_CELL,
        INLINE_CODE,
        CODE_BLOCK
    }

    public sealed interface Result {
        record Located(List<At> positions) implements Result {
            public Located {
                if (!(positions instanceof LocatedPositions)) {
                    positions = List.copyOf(positions);
                }
            }
        }

        record Misplaced(int ordinal) implements Result {}
    }

    private static final class LocatedPositions extends AbstractList<At> implements RandomAccess {
        private final List<At> positions;

        private LocatedPositions(List<At> positions) {
            this.positions = positions;
        }

        @Override
        public At get(int index) {
            return positions.get(index);
        }

        @Override
        public int size() {
            return positions.size();
        }
    }

    @MarkdownInternal
    public static final class At implements MarkdownOccurrence.Placement.Input {
        private final MarkdownTree template;
        private final Slot slot;
        private final Position position;
        private final Node node;
        private final MarkdownLiteralProjection.Range range;

        private At(Location location, Position position, Node node, MarkdownLiteralProjection.Range range) {
            this.template = location.template;
            this.slot = Objects.requireNonNull(location.current);
            this.position = position;
            this.node = node;
            this.range = range;
        }

        @Override
        public int ordinal() {
            return slot.ordinal;
        }

        public Position position() {
            return position;
        }

        int start() {
            return slot.start;
        }

        int endExclusive() {
            return slot.endExclusive;
        }

        MarkdownTree template() {
            return template;
        }
    }

    static boolean follows(At next, At previous) {
        return next.slot.follows(previous.slot);
    }

    static Node node(At at) {
        return at.node;
    }

    static MarkdownLiteralProjection.Range range(At at) {
        return at.range;
    }

    private static final class Location {
        private final MarkdownTree template;
        private final Iterator<Slot> slots;
        private final List<At> positions = new ArrayList<>();
        private final MarkdownEntities entities = new MarkdownEntities();
        private @Nullable Slot current;
        private boolean invalid;

        private Location(MarkdownTree template, Iterator<Slot> slots) {
            this.template = template;
            this.slots = slots;
            advance();
        }

        private void advance() {
            if (!slots.hasNext()) {
                current = null;
                return;
            }
            Slot next = slots.next();
            Slot previous = current;
            current = next;
            String source = template.source();
            invalid = next.ordinal < 0
                    || previous != null && !next.follows(previous)
                    || next.start < 0
                    || next.start >= next.endExclusive
                    || next.endExclusive > source.length()
                    || splitsSurrogate(source, next.start)
                    || splitsSurrogate(source, next.endExclusive);
        }

        private static boolean splitsSurrogate(String source, int offset) {
            return offset != 0
                    && offset < source.length()
                    && Character.isHighSurrogate(source.charAt(offset - 1))
                    && Character.isLowSurrogate(source.charAt(offset));
        }

        private void visit(Node node, Position inherited, @Nullable TableOffsets table) {
            if (current == null
                    || invalid
                    || node instanceof Image
                    || MarkdownTree.hidden(node)
                    || node instanceof Link && !hasLinkLabel(node, table)) {
                return;
            }
            switch (node) {
                case Text text -> locateLiteral(text, inherited, table);
                case Code code -> locateLiteral(code, Position.INLINE_CODE, table);
                case FencedCodeBlock code -> locateLiteral(code, Position.CODE_BLOCK, null);
                case IndentedCodeBlock code -> locateLiteral(code, Position.CODE_BLOCK, null);
                default -> {
                    Position position = switch (node) {
                        case Link ignored -> Position.LINK_LABEL;
                        case TableCell ignored -> Position.TABLE_CELL;
                        default -> inherited;
                    };
                    TableOffsets offsets = table;
                    if (node instanceof TableCell && !node.getSourceSpans().isEmpty()) {
                        offsets = new TableOffsets(
                                template.source(), node.getSourceSpans().getFirst());
                    }
                    for (Node child = node.getFirstChild();
                            child != null && current != null && !invalid;
                            child = child.getNext()) {
                        visit(child, position, offsets);
                    }
                }
            }
        }

        private boolean hasLinkLabel(Node node, @Nullable TableOffsets table) {
            var spans = node.getSourceSpans();
            if (spans.isEmpty()) {
                return false;
            }
            SourceSpan span = spans.getFirst();
            int start = table == null ? span.getInputIndex() : table.originalStart(span);
            return start >= 0
                    && start < template.source().length()
                    && template.source().charAt(start) == '[';
        }

        private void locateLiteral(Node node, Position position, @Nullable TableOffsets table) {
            Slot next = current;
            List<SourceSpan> spans = node.getSourceSpans();
            if (table != null && spans.size() == 1) {
                var translated = table.original(spans.getFirst());
                spans = translated == null ? List.of() : List.of(translated);
            }
            if (next == null || spans.isEmpty() || next.start < spans.getFirst().getInputIndex()) {
                invalid |= next != null && !spans.isEmpty();
                return;
            }
            var last = spans.getLast();
            if (next.start >= last.getInputIndex() + last.getLength()) {
                return;
            }
            var projection = MarkdownLiteralProjection.create(template.source(), node, spans, table != null);
            if (projection == null) {
                return;
            }
            while ((next = current) != null && !invalid && next.start < projection.sourceEnd()) {
                var range = projection.locate(next.start, next.endExclusive, entities);
                if (range == null) {
                    invalid = true;
                    return;
                }
                Position classified = position;
                if (position == Position.INLINE
                        && node.getParent() instanceof Paragraph paragraph
                        && paragraph.getFirstChild() == node
                        && node.getNext() == null
                        && range.start() == 0
                        && range.endExclusive() == projection.literalLength()) {
                    classified = Position.BLOCK;
                }
                positions.add(new At(this, classified, node, range));
                advance();
            }
        }
    }

    static final class TableOffsets {
        private final String source;
        private final int end;
        private int raw;
        private int normalized;

        TableOffsets(String source, SourceSpan cell) {
            this.source = source;
            raw = cell.getInputIndex();
            normalized = raw;
            end = raw + cell.getLength();
        }

        @Nullable
        SourceSpan original(SourceSpan span) {
            int rawStart = originalStart(span);
            if (rawStart < 0) {
                return null;
            }
            int normalizedEnd = span.getInputIndex() + span.getLength();
            advanceTo(normalizedEnd);
            return normalized == normalizedEnd
                    ? SourceSpan.of(span.getLineIndex(), span.getColumnIndex(), rawStart, raw - rawStart)
                    : null;
        }

        private int originalStart(SourceSpan span) {
            int start = span.getInputIndex();
            if (start < normalized) {
                return -1;
            }
            advanceTo(start);
            return normalized == start && raw < end ? raw : -1;
        }

        private void advanceTo(int target) {
            while (normalized < target && raw < end) {
                if (source.charAt(raw++) == '\\' && raw < end && source.charAt(raw) == '|') {
                    raw++;
                }
                normalized++;
            }
        }
    }
}
