package org.libprunus.document.markdown;

import java.util.Objects;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.ListBlock;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.ThematicBreak;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownEmission.Control;
import org.libprunus.document.markdown.MarkdownEmission.Mode;
import org.libprunus.document.markdown.MarkdownInsertions.Position;
import org.libprunus.document.markdown.MarkdownLiteralProjection.Range;
import org.libprunus.document.markdown.MarkdownOccurrence.Placement;
import org.libprunus.document.markdown.MarkdownSource.BlockInput;
import org.libprunus.document.markdown.MarkdownSource.Insertion;

final class MarkdownSourceBlocks {
    private final MarkdownPlanBuilder builder;
    private final @Nullable MarkdownInsertionCursor insertions;

    MarkdownSourceBlocks(MarkdownPlanBuilder builder, @Nullable MarkdownInsertionCursor insertions) {
        this.builder = builder;
        this.insertions = insertions;
    }

    void template(MarkdownTree tree) {
        children(tree.root(), MarkdownOccurrence.template(tree), new Siblings(true), MarkdownInlineContext.PARAGRAPH);
    }

    void blocks(Iterable<BlockInput> inputs) {
        var siblings = new Siblings(true);
        int ordinal = 0;
        for (BlockInput input : inputs) {
            int emissionStart = builder.emissions().size() + (siblings.present ? 1 : 0);
            switch (input) {
                case BlockInput.Literal literal -> {
                    if (!literal.text().isEmpty()) {
                        String value = literal.text();
                        int offset = MarkdownAutolinks.firstLinkOffset(value);
                        if (offset < 0 && endsWithoutSuccessor(value)) offset = value.lastIndexOf('\n');
                        if (offset >= 0) {
                            throw new MarkdownPlanBuilder.Refused(new MarkdownSource.Result.Misplaced(ordinal, offset));
                        }
                        siblings.advance(literal);
                        builder.add(MarkdownVisible.BLOCK);
                        builder.retainedText(value, new Range(0, value.length()));
                        builder.add(MarkdownVisible.END);
                        builder.blockCoordinate(ordinal, emissionStart);
                    }
                }
                case BlockInput.Parsed parsed -> {
                    if (firstBlock(parsed.tree()) != null) {
                        var occurrence = MarkdownOccurrence.input(parsed.tree(), new Placement.Block(ordinal, 0));
                        children(parsed.tree().root(), occurrence, siblings, MarkdownInlineContext.PARAGRAPH);
                        builder.blockCoordinate(ordinal, emissionStart);
                    }
                }
            }
            ordinal++;
        }
    }

    void definitions() {
        for (var definition : builder.definitions()) {
            builder.boundary("\n\n");
            builder.add(MarkdownVisible.DEFINITION);
            builder.begin(Mode.RAW);
            builder.marker("[^");
            builder.add(definition.label());
            builder.marker("]: ");
            builder.add(MarkdownVisible.SPACE);
            builder.add(MarkdownEmission.Indent.spaces(MarkdownDepthSyntax.CODE_INDENT));
            children(definition.original(), definition.occurrence(), new Siblings(), MarkdownInlineContext.DEFINITION);
            builder.add(Control.DEDENT);
            builder.add(MarkdownVisible.END);
        }
    }

    private void children(
            Node parent, MarkdownOccurrence occurrence, Siblings siblings, MarkdownInlineContext context) {
        var cursor = occurrence.templateInsertions(insertions);
        for (Node block = parent.getFirstChild(); block != null; block = block.getNext()) {
            if (MarkdownTree.hidden(block)) {
                continue;
            }
            if (block instanceof org.commonmark.ext.task.list.items.TaskListItemMarker task) {
                builder.begin(Mode.RAW);
                builder.marker(task.isChecked() ? "[x] " : "[ ] ");
                builder.add(task.isChecked() ? MarkdownVisible.CHECKED : MarkdownVisible.UNCHECKED);
                builder.add(MarkdownVisible.SPACE);
                continue;
            }
            Node first = block.getFirstChild();
            Insertion insertion =
                    block instanceof Paragraph && first != null && cursor != null ? cursor.at(first) : null;
            if (insertion instanceof Insertion.Text text
                    && text.at().position() == Position.BLOCK
                    && text.text().isEmpty()) {
                var at = Objects.requireNonNull(cursor).consume(insertion);
                builder.coordinate(at);
                builder.split();
            } else if (insertion instanceof Insertion.Markdown markdown
                    && markdown.at().position() == Position.BLOCK) {
                var at = Objects.requireNonNull(cursor).consume(insertion);
                builder.split();
                children(markdown.tree().root(), MarkdownOccurrence.input(markdown.tree(), at), siblings, context);
                builder.coordinate(at);
                builder.split();
            } else {
                siblings.advance(block);
                builder.add(MarkdownVisible.BLOCK);
                render(block, occurrence, context, cursor, siblings);
                builder.add(MarkdownVisible.END);
            }
        }
    }

    private void render(
            Node block,
            MarkdownOccurrence occurrence,
            MarkdownInlineContext context,
            @Nullable MarkdownInsertionCursor cursor,
            Siblings siblings) {
        switch (block) {
            case Paragraph paragraph ->
                new MarkdownSourceInlines(builder, cursor, context).render(paragraph, occurrence);
            case Heading heading -> {
                builder.begin(Mode.RAW);
                builder.add(new MarkdownEmission.Repeated('#', heading.getLevel()));
                builder.marker(" ");
                new MarkdownSourceInlines(builder, cursor, context.singleLine()).render(heading, occurrence);
            }
            case BlockQuote quote -> {
                builder.begin(Mode.RAW);
                if (quote.getFirstChild() == null) {
                    builder.marker(">");
                } else {
                    builder.add(new MarkdownEmission.Indent("> "));
                    children(quote, occurrence, new Siblings(), context);
                    builder.add(Control.DEDENT);
                }
            }
            case ListBlock list -> list(list, occurrence, context, siblings);
            case FencedCodeBlock code -> {
                builder.begin(Mode.RAW);
                MarkdownSourceCode.fenced(
                        builder, MarkdownSourceCode.replace(builder, cursor, code, code.getLiteral()), code.getInfo());
            }
            case IndentedCodeBlock code -> {
                builder.begin(Mode.RAW);
                String literal = MarkdownSourceCode.replace(builder, cursor, code, code.getLiteral());
                if (siblings.topLevel) {
                    builder.add(MarkdownEmission.IndentedCode.of(literal));
                } else if (siblings.fenceCode) {
                    MarkdownSourceCode.fenced(builder, literal, null);
                } else {
                    MarkdownSourceCode.indented(builder, literal);
                }
            }
            case ThematicBreak ignored -> {
                builder.begin(Mode.RAW);
                builder.marker("***");
            }
            case TableBlock table ->
                MarkdownSourceTables.render(
                        builder, table, occurrence, new MarkdownSourceInlines(builder, cursor, context.singleLine()));
            case HtmlBlock html -> {
                int offset = MarkdownAutolinks.firstExtensionOffset(html.getLiteral());
                if (offset >= 0) {
                    var placement = occurrence.at(block);
                    throw (placement instanceof Placement.Parsed parsed ? parsed.atLiteral(offset) : placement)
                            .misplaced();
                }
                builder.begin(Mode.HTML);
                builder.fragment(html.getLiteral(), Mode.HTML);
            }
            default -> throw occurrence.at(block).misplaced();
        }
    }

    private void list(ListBlock list, MarkdownOccurrence occurrence, MarkdownInlineContext context, Siblings siblings) {
        for (Node item = list.getFirstChild(); item != null; item = item.getNext()) {
            if (item != list.getFirstChild()) {
                builder.boundary(list.isTight() ? "\n" : "\n\n");
            }
            builder.add(MarkdownVisible.ITEM);
            int indentation;
            if (list instanceof OrderedList ordered) {
                int number = ordered.getMarkerStartNumber();
                builder.begin(Mode.RAW);
                builder.add(new MarkdownEmission.ListNumber(number));
                indentation = MarkdownDepthSyntax.decimalDigits(number) + 2;
            } else {
                builder.begin(Mode.RAW);
                indentation = 2;
            }
            if (siblings.topLevel) {
                builder.add(MarkdownEmission.Control.LIST_MARKER);
            } else {
                builder.marker(siblings.marker.spelling);
            }
            if (item.getFirstChild() != null) {
                builder.marker(" ");
                builder.add(MarkdownEmission.Indent.spaces(indentation));
                children(item, occurrence, new Siblings(list.isTight() ? "\n" : "\n\n"), context);
                builder.add(Control.DEDENT);
            }
            builder.add(MarkdownVisible.END);
        }
    }

    static @Nullable Node firstBlock(MarkdownTree tree) {
        return nextBlock(tree.root().getFirstChild());
    }

    static @Nullable Node inlineParagraph(MarkdownTree tree) {
        Node first = firstBlock(tree);
        return first instanceof Paragraph && nextBlock(first.getNext()) == null ? first : null;
    }

    private static @Nullable Node nextBlock(@Nullable Node node) {
        while (node != null && MarkdownTree.hidden(node)) {
            node = node.getNext();
        }
        return node;
    }

    private static boolean endsWithoutSuccessor(String text) {
        int lastBreak = text.lastIndexOf('\n');
        return lastBreak >= 0 && text.substring(lastBreak + 1).isBlank();
    }

    private final class Siblings {
        private final String separator;
        private final boolean topLevel;
        private MarkdownEmission.BlockStart previous = MarkdownEmission.BlockStart.OTHER;
        private MarkdownEmission.ListMarker marker = MarkdownEmission.ListMarker.NONE;
        private boolean present;
        private boolean fenceCode;

        private Siblings() {
            this(false);
        }

        private Siblings(boolean topLevel) {
            this.topLevel = topLevel;
            separator = "\n\n";
        }

        private Siblings(String separator) {
            this.separator = separator;
            topLevel = false;
        }

        private void advance(Object next) {
            if (present) {
                builder.boundary(separator);
            }
            var kind = switch (next) {
                case BulletList ignored -> MarkdownEmission.BlockStart.BULLET;
                case OrderedList ignored -> MarkdownEmission.BlockStart.ORDERED;
                case IndentedCodeBlock ignored -> MarkdownEmission.BlockStart.INDENTED;
                default -> MarkdownEmission.BlockStart.OTHER;
            };
            if (topLevel) {
                builder.startBlock(kind);
            } else {
                marker = kind.markerAfter(marker);
                fenceCode = previous.requiresFenceBeforeCode();
            }
            previous = kind;
            present = true;
        }
    }
}
