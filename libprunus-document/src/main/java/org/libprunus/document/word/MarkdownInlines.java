package org.libprunus.document.word;

import java.math.BigInteger;
import org.apache.poi.xwpf.usermodel.IRunBody;
import org.apache.poi.xwpf.usermodel.XWPFRelation;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.commonmark.ext.footnotes.FootnoteReference;
import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.jspecify.annotations.Nullable;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;

final class MarkdownInlines {
    private final MarkdownStyles styles;
    private final MarkdownRuns runs;
    private final MarkdownNotes notes;
    private final StringBuilder pending = new StringBuilder();
    private int boldDepth;
    private int italicDepth;
    private int strikeDepth;
    private @Nullable CTRPr baseProperties;
    private @Nullable CTHyperlink hyperlink;

    MarkdownInlines(MarkdownStyles styles, MarkdownRuns runs, MarkdownNotes notes) {
        this.styles = styles;
        this.runs = runs;
        this.notes = notes;
    }

    MarkdownInlines formattedLike(XWPFRun format) {
        baseProperties = format.getCTR().isSetRPr() ? format.getCTR().getRPr() : null;
        return this;
    }

    MarkdownInlines allBold() {
        boldDepth++;
        return this;
    }

    MarkdownInlines startingWith(String text) {
        pending.append(text);
        return this;
    }

    void render(Node container) {
        Node node = container.getFirstChild();
        while (node != null) {
            enter(node);
            Node next = node instanceof Image ? null : node.getFirstChild();
            Node current = node;
            while (next == null) {
                leave(current);
                next = current.getNext();
                if (next == null) {
                    current = current.getParent();
                    if (current == container) {
                        finish();
                        return;
                    }
                }
            }
            node = next;
        }
        finish();
    }

    void finish() {
        flush();
    }

    void literal(String text) {
        int start = 0;
        for (int end = WordLines.terminatorFrom(text, 0); end >= 0; end = WordLines.terminatorFrom(text, start)) {
            pending.append(text, start, end);
            lineBreak();
            start = WordLines.past(text, end);
        }
        pending.append(text, start, text.length());
    }

    private void enter(Node node) {
        switch (node) {
            case Text text -> pending.append(text.getLiteral());
            case SoftLineBreak ignored -> pending.append(' ');
            case HardLineBreak ignored -> lineBreak();
            case HtmlInline html -> literal(html.getLiteral());
            case Code code -> code(code.getLiteral());
            case Emphasis ignored -> {
                flush();
                italicDepth++;
            }
            case StrongEmphasis ignored -> {
                flush();
                boldDepth++;
            }
            case Strikethrough ignored -> {
                flush();
                strikeDepth++;
            }
            case Link link -> openLink(link);
            case Image image -> literal(altText(image));
            case FootnoteReference reference -> footnote(reference.getLabel());
            default ->
                throw new IllegalStateException(
                        "Unsupported Markdown inline: " + node.getClass().getName());
        }
    }

    private void leave(Node node) {
        switch (node) {
            case Emphasis ignored -> {
                flush();
                italicDepth--;
            }
            case StrongEmphasis ignored -> {
                flush();
                boldDepth--;
            }
            case Strikethrough ignored -> {
                flush();
                strikeDepth--;
            }
            case Link ignored -> closeLink();
            default -> {}
        }
    }

    private void openLink(Link link) {
        String destination = link.getDestination();
        if (destination.isEmpty()) {
            return;
        }
        flush();
        @Nullable
        CTHyperlink created = switch (runs) {
            case MarkdownRuns.Appending appending ->
                appending.paragraph().getCTP().addNewHyperlink();
            case MarkdownRuns.Inserting inserting -> inserting.insertion().newHyperlink();
        };
        if (created == null) {
            return;
        }
        String relationshipId = runs.paragraph()
                .getPart()
                .getPackagePart()
                .addExternalRelationship(
                        MarkdownDestinations.encoded(destination), XWPFRelation.HYPERLINK.getRelation())
                .getId();
        created.setId(relationshipId);
        String title = link.getTitle();
        if (title != null && !title.isEmpty()) {
            created.setTooltip(title);
        }
        hyperlink = created;
    }

    private void closeLink() {
        if (hyperlink != null) {
            flush();
            hyperlink = null;
        }
    }

    private void footnote(String label) {
        switch (notes) {
            case MarkdownNotes.Inside ignored ->
                pending.append("[^").append(label).append(']');
            case MarkdownNotes.Available available -> {
                flush();
                BigInteger id = available.footnotes().write(label);
                styles.markAsReference(formattedRun())
                        .getCTR()
                        .addNewFootnoteReference()
                        .setId(id);
            }
        }
    }

    private static String altText(Image image) {
        StringBuilder words = new StringBuilder();
        Node node = image.getFirstChild();
        while (node != null) {
            switch (node) {
                case Text text -> words.append(text.getLiteral());
                case Code code -> words.append(code.getLiteral());
                case HtmlInline html -> words.append(html.getLiteral());
                case SoftLineBreak ignored -> words.append(' ');
                default -> {}
            }
            Node next = node.getFirstChild();
            Node current = node;
            while (next == null && current != image) {
                next = current.getNext();
                if (next == null) {
                    current = current.getParent();
                }
            }
            node = next;
        }
        return words.toString();
    }

    private void flush() {
        if (!pending.isEmpty()) {
            XWPFRun run = formattedRun();
            run.setText(pending.toString());
            pending.setLength(0);
        }
    }

    private void lineBreak() {
        flush();
        XWPFRun run = newRun();
        run.addBreak();
    }

    private void code(String literal) {
        flush();
        XWPFRun run = formattedRun();
        String characterStyle = styles.id(MarkdownStyle.CODE_CHARACTER);
        if (characterStyle == null) {
            run.setFontFamily(MarkdownStyles.MONOSPACE_FONT);
        } else {
            run.setStyle(characterStyle);
        }
        run.setText(literal);
    }

    private XWPFRun formattedRun() {
        XWPFRun run = newRun();
        if (baseProperties != null) {
            run.getCTR().setRPr((CTRPr) baseProperties.copy());
        }
        if (hyperlink != null) {
            styles.markAsLink(run);
        }
        if (boldDepth > 0) {
            run.setBold(true);
        }
        if (italicDepth > 0) {
            run.setItalic(true);
        }
        if (strikeDepth > 0) {
            run.setStrikeThrough(true);
        }
        return run;
    }

    private XWPFRun newRun() {
        CTHyperlink link = hyperlink;
        if (link != null) {
            return new XWPFRun(link.addNewR(), (IRunBody) runs.paragraph());
        }
        return switch (runs) {
            case MarkdownRuns.Appending appending -> appending.paragraph().createRun();
            case MarkdownRuns.Inserting inserting -> inserting.insertion().newRun();
        };
    }
}
