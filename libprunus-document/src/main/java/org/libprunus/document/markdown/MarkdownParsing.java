package org.libprunus.document.markdown;

import java.util.List;
import java.util.Objects;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.footnotes.FootnotesExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Node;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.parser.PostProcessor;
import org.libprunus.document.DocumentRefusal.Stage;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.rendering.MarkdownRefusal;

@MarkdownInternal
public final class MarkdownParsing {
    private static final Parser PARSER = parser(MarkdownLimits.builder().build(), List.of());

    private MarkdownParsing() {}

    public static MarkdownParse parse(String source, MarkdownBudget budget) {
        return parse(source, budget, source.startsWith("\uFEFF") ? 1 : 0);
    }

    public static MarkdownParse parseDecoded(String source, MarkdownBudget budget) {
        return parse(source, budget, 0);
    }

    private static MarkdownParse parse(String source, MarkdownBudget budget, int start) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(budget);
        budget.beginParse();
        if (budget.cancelled()) {
            return refuse(MarkdownRefusal.CANCELLED, Stage.SOURCE_ADMISSION);
        }

        int sourceLength = source.length() - start;
        MarkdownRefusal sourceRefusal = budget.chargeSourceCharacters(sourceLength);
        if (sourceRefusal != null) {
            return refuse(MarkdownRefusal.SOURCE_LIMIT, sourceRefusal, Stage.SOURCE_ADMISSION);
        }

        String submitted = start == 0 ? source : source.substring(start);
        long tableAllowance = budget.remainingTableCells();
        int parserTableCells = budget.maximumParserTableCells();
        long tableCells = MarkdownTableBound.forParser(submitted, tableAllowance, parserTableCells);
        if (tableCells == MarkdownTableBound.PARSER_CELL_COUNT_EXCEEDED) {
            return refuse(MarkdownRefusal.TABLE_LIMIT, MarkdownRefusal.PARSER_TABLE_CELLS, Stage.TABLE_PREFLIGHT);
        }
        if (tableCells > tableAllowance) {
            return refuse(MarkdownRefusal.TABLE_LIMIT, budget.tableRefusal(tableAllowance), Stage.TABLE_PREFLIGHT);
        }
        var depth = budget.checkDepth(submitted);
        if (depth instanceof MarkdownDepthPreflight.Refused refused) return new MarkdownParse.Refused(refused.reason());
        budget.chargeTableCells(tableCells);
        if (budget.cancelled()) return refuse(MarkdownRefusal.CANCELLED, Stage.COMMONMARK_PARSE);
        Parser parser;
        if (depth instanceof MarkdownDepthPreflight.InspectInline) {
            parser = budget.inspectingParser();
        } else if (budget.usesDefaultParserDepth()
                && (tableCells == 0 || parserTableCells == MarkdownLimits.TABLE_CELLS)) {
            parser = PARSER;
        } else {
            parser = budget.configuredParser();
        }
        Node root = parser.parse(submitted);
        if (budget.cancelled()) return refuse(MarkdownRefusal.CANCELLED, Stage.SYNTAX_TREE);
        MarkdownScan.Outcome outcome = scan(root, budget).decideAfterExtensions();

        return switch (outcome) {
            case MarkdownScan.Outcome.Cancelled ignored -> refuse(MarkdownRefusal.CANCELLED, Stage.SYNTAX_TREE);
            case MarkdownScan.Outcome.TooDeep ignored -> refuse(MarkdownRefusal.NESTING_LIMIT, Stage.SYNTAX_TREE);
            case MarkdownScan.Outcome.ListsTooDeep ignored ->
                refuse(MarkdownRefusal.NESTING_LIMIT, MarkdownRefusal.LIST_DEPTH, Stage.SYNTAX_TREE);
            case MarkdownScan.Outcome.TooManyNodes ignored -> refuse(MarkdownRefusal.NODE_LIMIT, Stage.SYNTAX_TREE);
            case MarkdownScan.Outcome.Complete complete -> {
                if (MarkdownLinkTargets.policy().rawHtml() == MarkdownLinkTargets.RawHtml.OMIT) {
                    removeHtml(root);
                }
                MarkdownTree tree = new MarkdownTree(root, submitted, complete, tableCells);
                budget.retain(sourceLength);
                yield new MarkdownParse.Parsed(tree);
            }
        };
    }

    private static void removeHtml(Node root) {
        Node node = root.getFirstChild();
        while (node != null) {
            Node current = node;
            if (node.getFirstChild() != null) {
                node = node.getFirstChild();
            } else {
                while (node != root && node.getNext() == null) node = node.getParent();
                node = node == root ? null : node.getNext();
            }
            if (current instanceof HtmlBlock || current instanceof HtmlInline) current.unlink();
        }
    }

    private static MarkdownParse.Refused refuse(MarkdownRefusal rule, Stage stage) {
        return refuse(rule, rule, stage);
    }

    private static MarkdownParse.Refused refuse(MarkdownRefusal reason, MarkdownRefusal rule, Stage stage) {
        rule.log(stage);
        return new MarkdownParse.Refused(reason);
    }

    static int tableLimit(MarkdownLimits limits) {
        return (int) Math.min(limits.maximumTableCells(), Integer.MAX_VALUE);
    }

    static Parser parser(MarkdownLimits limits, List<PostProcessor> beforeExtensions) {
        int cells = tableLimit(limits);
        List<Extension> extensions = List.of(
                TablesExtension.builder()
                        .maxCells(cells == 0 ? MarkdownLimits.TABLE_CELLS : cells)
                        .build(),
                StrikethroughExtension.builder().requireTwoTildes(false).build(),
                AutolinkExtension.create(),
                TaskListItemsExtension.create(),
                FootnotesExtension.create());
        var builder = Parser.builder();
        beforeExtensions.forEach(builder::postProcessor);
        return builder.extensions(extensions)
                .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
                .maxOpenBlockParsers(limits.maximumOpenBlockParsers())
                .maxInlineNesting(limits.maximumInlineNesting())
                .build();
    }

    private static MarkdownScan scan(Node root, MarkdownBudget budget) {
        return MarkdownScan.forTree(root)
                .maximumNesting(budget.maximumNesting())
                .maximumListDepth(budget.maximumListDepth())
                .maximumNodes(budget.maximumNodes())
                .cancelledWhen(budget::cancelled)
                .build();
    }

    static Node inspect(Node root, MarkdownBudget budget) {
        return scan(root, budget).protectBeforeExtensions();
    }
}
