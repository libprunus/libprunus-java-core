package org.libprunus.document.word;

import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.footnotes.FootnotesExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.Node;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

final class MarkdownValues {
    private static final String BYTE_ORDER_MARK = "\uFEFF";
    private static final int MAXIMUM_TABLE_CELLS = TablesExtension.DEFAULT_MAX_CELLS;
    private static final List<Extension> EXTENSIONS = List.of(
            TablesExtension.builder().maxCells(MAXIMUM_TABLE_CELLS).build(),
            StrikethroughExtension.create(),
            AutolinkExtension.create(),
            TaskListItemsExtension.create(),
            FootnotesExtension.create());
    private static final Parser PARSER = Parser.builder()
            .extensions(EXTENSIONS)
            .includeSourceSpans(IncludeSourceSpans.BLOCKS)
            .build();

    private final XWPFDocument document;
    private final WordLimits limits;
    private final MarkdownStyles styles;
    private final MarkdownNumbering numbering;
    private final MarkdownFootnoteStore footnotes;

    MarkdownValues(XWPFDocument document, WordLimits limits) {
        this.document = document;
        this.limits = limits;
        this.styles = new MarkdownStyles(document);
        this.numbering = new MarkdownNumbering(document);
        this.footnotes = new MarkdownFootnoteStore(document);
    }

    XWPFDocument document() {
        return document;
    }

    MarkdownStyles styles() {
        return styles;
    }

    MarkdownNumbering numbering() {
        return numbering;
    }

    MarkdownFootnoteStore footnotes() {
        return footnotes;
    }

    MarkdownParse parse(NamedValue named) {
        String value = named.value();
        if (value.length() > limits.maximumValueCharacters()) {
            return new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG);
        }
        String source = value.startsWith(BYTE_ORDER_MARK) ? value.substring(BYTE_ORDER_MARK.length()) : value;
        long tableCeiling = Math.min(limits.maximumValueCharacters(), MAXIMUM_TABLE_CELLS);
        long sourceCells = MarkdownTableBound.of(source, 0, source.length(), tableCeiling);
        if (sourceCells > tableCeiling) {
            return new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG);
        }
        Node tree = PARSER.parse(source);
        MarkdownScan scan = MarkdownScan.of(tree, source, limits.maximumNesting(), limits.maximumValueCharacters());
        if (scan.tooDeep()) {
            return new MarkdownParse.Refused(WordValueRefusal.NESTING_TOO_DEEP);
        }
        if (value.length() + scan.copiedCharacters() > limits.maximumValueCharacters()
                || sourceCells + scan.copiedCells() > limits.maximumValueCharacters()) {
            return new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG);
        }
        return new MarkdownParse.Parsed(new ParsedMarkdown(this, tree, scan));
    }
}
