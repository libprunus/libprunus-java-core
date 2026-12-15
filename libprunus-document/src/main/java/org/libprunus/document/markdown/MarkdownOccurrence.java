package org.libprunus.document.markdown;

import java.util.IdentityHashMap;
import java.util.Map;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.node.Node;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownPlanBuilder.Definition;
import org.libprunus.document.markdown.MarkdownPlanBuilder.Refused;
import org.libprunus.document.markdown.MarkdownSource.Result;

final class MarkdownOccurrence {
    final MarkdownTree tree;
    final Placement placement;
    final Map<FootnoteDefinition, Definition> definitions;

    private MarkdownOccurrence(MarkdownTree tree, Placement placement) {
        this.tree = tree;
        this.placement = placement;
        definitions = tree.holdsFootnotes() ? new IdentityHashMap<>() : Map.of();
    }

    static MarkdownOccurrence template(MarkdownTree tree) {
        return new MarkdownOccurrence(tree, Placement.Template.INSTANCE);
    }

    static MarkdownOccurrence input(MarkdownTree tree, Placement.Input placement) {
        return new MarkdownOccurrence(tree, placement);
    }

    @Nullable
    MarkdownInsertionCursor templateInsertions(@Nullable MarkdownInsertionCursor insertions) {
        return isInput() ? null : insertions;
    }

    Placement at(Node node) {
        if (placement instanceof Placement.Block block) {
            for (var current = node; current != null; current = current.getParent()) {
                if (!current.getSourceSpans().isEmpty()) {
                    return new Placement.Parsed(block.ordinal(), tree, current);
                }
            }
        }
        return placement;
    }

    boolean isInput() {
        return placement instanceof Placement.Input;
    }

    sealed interface Placement {
        default Refused misplaced() {
            return switch (this) {
                case Template ignored -> new Refused(new Result.TemplateMisplaced());
                case Parsed parsed -> parsed.atLiteral(0).misplaced();
                case Block block -> new Refused(new Result.Misplaced(block.ordinal(), block.localOffset()));
                case Input input -> MarkdownPlanBuilder.misplaced(input.ordinal());
            };
        }

        enum Template implements Placement {
            INSTANCE
        }

        sealed interface Input extends Placement permits MarkdownInsertions.At, Block, Parsed {
            int ordinal();
        }

        record Parsed(int ordinal, MarkdownTree tree, Node node) implements Input {
            Block atLiteral(int offset) {
                var spans = node.getSourceSpans();
                int start = spans.getFirst().getInputIndex();
                if (offset == 0) return new Block(ordinal, start);
                var projection = MarkdownLiteralProjection.create(tree.source(), node, spans, false);
                if (projection != null) return new Block(ordinal, projection.sourceAt(offset));
                for (var span : spans) {
                    if (offset <= span.getLength()) return new Block(ordinal, span.getInputIndex() + offset);
                    offset -= span.getLength() + 1;
                }
                return new Block(ordinal, start);
            }
        }

        record Block(int ordinal, int localOffset) implements Input {}
    }
}
