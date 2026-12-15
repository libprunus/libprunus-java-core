package org.libprunus.document.word.body;

import static org.libprunus.document.word.body.BodyTraversal.unsupported;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.text.Utf8;
import org.libprunus.document.text.visible.VisibleText;
import org.libprunus.document.word.body.BodyTraversal.Item;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.document.word.packagefile.WordSpool;
import org.libprunus.file.OfficePackageRequest;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

public final class WordBodyText {
    private static final int CHECK_INTERVAL = 1024;

    private enum Field {
        INSTRUCTION,
        RESULT
    }

    private final BodyTraversal traversal;
    private final WordEffectiveVisibility visibility;
    private final ArrayDeque<Field> fields = new ArrayDeque<>();
    private int instructions;
    private final StringBuilder text = new StringBuilder();
    private final VisibleText visible = new VisibleText(this::append);
    private int remainingBytes;

    private WordBodyText(WordBodyParts document, WordBodyLimits limits) throws IOException, InvalidFormatException {
        traversal = new BodyTraversal(limits);
        visibility = new WordEffectiveVisibility(document, traversal);
        remainingBytes = limits.outputBytes;
    }

    public static WordBodyReading read(InputStream input, WordLimits packageLimits, WordBodyLimits limits)
            throws IOException {
        return read(input, packageLimits, limits, OfficePackageRequest.Format.STANDARD);
    }

    public static WordBodyReading read(
            InputStream input, WordLimits packageLimits, WordBodyLimits limits, OfficePackageRequest.Format format)
            throws IOException {
        try (WordSpool spool = WordSpool.copyOf(input, packageLimits, PackageAccess.READ, limits::stopped, format)) {
            return switch (spool.content()) {
                case WordSpool.Content.Cancelled ignored -> new WordBodyReading.Cancelled();
                case WordSpool.Content.Rejected rejected -> new WordBodyReading.Rejected(rejected.reason());
                case WordSpool.Content.Accepted opened -> {
                    if (limits.stopped()) yield new WordBodyReading.Cancelled();
                    var parts = new WordBodyParts(opened.wordPackage());
                    Element root = parts.body();
                    yield new WordBodyText(parts, limits).body(root);
                }
            };
        } catch (BodyTraversal.Stopped stopped) {
            return stopped.result;
        } catch (InvalidFormatException malformedPart) {
            return new WordBodyReading.Rejected(WordRejection.NOT_A_WORD_DOCUMENT);
        }
    }

    private WordBodyReading body(Element root) {
        traversal.visit(0);
        new Blocks(null).walk(new Item(root, 0));
        if (!fields.isEmpty()) throw unsupported();
        traversal.checkpoint();
        return new WordBodyReading.Read(text.toString());
    }

    private void append(String value) {
        for (int start = 0; start < value.length(); ) {
            traversal.checkpoint();
            int end = Math.min(value.length(), start + CHECK_INTERVAL);
            if (end < value.length()
                    && Character.isHighSurrogate(value.charAt(end - 1))
                    && Character.isLowSurrogate(value.charAt(end))) end++;
            int bytes = Utf8.lenientBytes(value, start, end);
            if (bytes > remainingBytes) throw new BodyTraversal.Stopped(new WordBodyReading.OutputLimit());
            remainingBytes -= bytes;
            start = end;
        }
        text.append(value);
    }

    private final class Blocks {
        private final WordTableVisibility.@Nullable Position tableStyle;
        private final List<Item> runs = new ArrayList<>();
        private boolean joining;

        Blocks(WordTableVisibility.@Nullable Position tableStyle) {
            this.tableStyle = tableStyle;
        }

        void walk(Item parent) {
            visible.open(null, "");
            traversal.blocks(parent, item -> {
                switch (item.name()) {
                    case "p" -> paragraph(item);
                    case "tbl" -> {
                        if (joining) throw unsupported();
                        table(item);
                    }
                    case "tcPr" -> {}
                    case "sectPr",
                            "bookmarkStart",
                            "bookmarkEnd",
                            "proofErr",
                            "commentRangeStart",
                            "commentRangeEnd" -> {}
                    default -> throw unsupported();
                }
            });
            if (joining) throw unsupported();
            visible.close();
        }

        void paragraph(Item paragraph) {
            var format = new ParagraphFormat();
            traversal.selected(paragraph, child -> {
                if (child.name().equals("pPr")) {
                    traversal.children(child, property -> {
                        switch (property.name()) {
                            case "cnfStyle" -> format.conditions.read(property);
                            case "pStyle" -> format.style = property.attribute("val");
                            case "numPr" -> format.numbering = visibility.numbering.selection(property);
                            case "rPr" ->
                                traversal.children(property, mark -> {
                                    switch (mark.name()) {
                                        case "del" -> format.deleted = true;
                                        case "moveFrom", "moveTo" -> throw unsupported();
                                        default -> {}
                                    }
                                });
                            default -> {}
                        }
                    });
                } else {
                    collect(child);
                }
            });
            joining = format.deleted;
            if (joining) return;
            visible.open(null, VisibleText.BLOCK_SEPARATOR);
            for (Item run : runs) renderRun(run, format, tableStyle);
            runs.clear();
            visible.close();
        }

        void collect(Item child) {
            switch (child.name()) {
                case "r" -> runs.add(child);
                case "hyperlink", "fldSimple" -> traversal.selected(child, this::collect);
                case "bookmarkStart",
                        "bookmarkEnd",
                        "proofErr",
                        "commentRangeStart",
                        "commentRangeEnd",
                        "permStart",
                        "permEnd",
                        "moveFromRangeStart",
                        "moveFromRangeEnd",
                        "moveToRangeStart",
                        "moveToRangeEnd" -> {}
                default -> throw unsupported();
            }
        }
    }

    private static final class ParagraphFormat {
        String style = "";
        WordNumberingVisibility.Selection numbering = WordNumberingVisibility.Selection.EMPTY;
        final WordTableVisibility.Overrides conditions = new WordTableVisibility.Overrides();
        boolean deleted;
    }

    private static final class RunFormat {
        String style = "";

        @Nullable
        Boolean direct;

        @Nullable
        Boolean hidden;

        boolean pastProperties;
    }

    private void renderRun(Item run, ParagraphFormat paragraph, WordTableVisibility.@Nullable Position tableStyle) {
        RunFormat format = new RunFormat();
        traversal.selected(run, item -> {
            if (item.name().equals("rPr") && format.pastProperties) throw unsupported();
            format.pastProperties = true;
            switch (item.name()) {
                case "rPr" ->
                    traversal.children(item, property -> {
                        switch (property.name()) {
                            case "vanish" -> {
                                if (format.direct != null) throw BodyTraversal.undetermined();
                                format.direct = WordEffectiveVisibility.enabled(property.attribute("val"));
                            }
                            case "rStyle" -> format.style = property.attribute("val");
                            default -> {}
                        }
                    });
                case "fldChar" -> field(item.attribute("fldCharType"));
                case "tab", "br", "cr", "t" -> {
                    if (instructions > 0) return;
                    if (format.hidden == null) {
                        format.hidden = visibility.hidden(
                                tableStyle == null ? null : tableStyle.override(paragraph.conditions),
                                paragraph.style,
                                format.style,
                                paragraph.numbering,
                                format.direct);
                    }
                    if (format.hidden) return;
                    switch (item.name()) {
                        case "tab" -> visible.literal("\t");
                        case "cr" -> visible.literal("\n");
                        case "br" -> {
                            String type = item.attribute("type");
                            if (type.isEmpty() || type.equals("textWrapping")) visible.literal("\n");
                        }
                        default -> {
                            for (Node child = item.element().getFirstChild();
                                    child != null;
                                    child = child.getNextSibling()) {
                                if (child.getNodeType() == Node.TEXT_NODE
                                        || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                                    visible.literal(child.getNodeValue());
                                } else if (child instanceof Element) throw unsupported();
                            }
                        }
                    }
                }
                case "instrText",
                        "delInstrText",
                        "delText",
                        "drawing",
                        "pict",
                        "object",
                        "lastRenderedPageBreak",
                        "commentReference",
                        "footnoteReference",
                        "endnoteReference",
                        "annotationRef" -> {}
                default -> throw unsupported();
            }
        });
    }

    private void field(String boundary) {
        switch (boundary) {
            case "begin" -> {
                fields.push(Field.INSTRUCTION);
                instructions++;
            }
            case "separate" -> {
                if (fields.poll() != Field.INSTRUCTION) throw unsupported();
                fields.push(Field.RESULT);
                instructions--;
            }
            case "end" -> {
                Field ended = fields.poll();
                if (ended == null) throw unsupported();
                if (ended == Field.INSTRUCTION) instructions--;
            }
            default -> throw unsupported();
        }
    }

    private void table(Item table) {
        var layout = new WordTableVisibility(traversal, table);
        visible.open(null, VisibleText.BLOCK_SEPARATOR);
        for (int index = 0; index < layout.rows.size(); index++) {
            var row = layout.rows.get(index);
            if (index > 0) visible.literal(VisibleText.LINE_SEPARATOR);
            int column = row.before;
            for (int cellIndex = 0; cellIndex < row.cells.size(); cellIndex++) {
                var cell = row.cells.get(cellIndex);
                if (cellIndex > 0) visible.literal(VisibleText.CELL_SEPARATOR);
                new Blocks(layout.position(index, row, column, cell)).walk(cell.content);
                column += cell.span;
            }
        }
        visible.close();
    }
}
