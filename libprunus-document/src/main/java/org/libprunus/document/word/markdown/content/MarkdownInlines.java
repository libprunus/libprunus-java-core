package org.libprunus.document.word.markdown.content;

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
import org.libprunus.document.markdown.MarkdownLinkTargets;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;

final class MarkdownInlines {
    private final MarkdownStyles styles;
    private final MarkdownDestinations destinations;
    private final MarkdownRuns runs;
    private final MarkdownNotes notes;
    private final StringBuilder pending = new StringBuilder();
    private int imageDepth;
    private int boldDepth;
    private int italicDepth;
    private int strikeDepth;
    private @Nullable CTRPr baseProperties;
    private @Nullable CTHyperlink hyperlink;

    MarkdownInlines(MarkdownValues values, MarkdownRuns runs, MarkdownNotes notes) {
        styles = values.styles();
        destinations = values.destinations;
        this.runs = runs;
        this.notes = notes;
    }

    MarkdownInlines formattedLike(XWPFRun format) {
        baseProperties = format.getCTR().isSetRPr() ? format.getCTR().getRPr() : null;
        return this;
    }

    MarkdownInlines startingWith(String text) {
        if (!text.isEmpty()) {
            XWPFRun marker = formattedRun();
            marker.setStyle(styles.id(MarkdownStyle.TASK_MARKER));
            marker.setText(text);
        }
        return this;
    }

    void render(Node container) {
        Node node = container.getFirstChild();
        while (node != null) {
            enter(node);
            Node next = node.getFirstChild();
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

    private void enter(Node node) {
        if (node instanceof Image) {
            imageDepth++;
            return;
        }
        if (imageDepth > 0) {
            switch (node) {
                case Text text -> pending.append(text.getLiteral());
                case Code code -> pending.append(code.getLiteral());
                case SoftLineBreak ignored -> pending.append(' ');
                case HardLineBreak ignored -> lineBreak();
                default -> {}
            }
            return;
        }
        switch (node) {
            case Text text -> pending.append(text.getLiteral());
            case SoftLineBreak ignored -> pending.append(' ');
            case HardLineBreak ignored -> lineBreak();
            case HtmlInline ignored -> {}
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
            case FootnoteReference reference -> footnote(reference.getLabel());
            default ->
                throw new IllegalStateException(
                        "Unsupported Markdown inline: " + node.getClass().getName());
        }
    }

    private void leave(Node node) {
        if (imageDepth > 0) {
            if (node instanceof Image) imageDepth--;
            return;
        }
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
        String destination = MarkdownLinkTargets.approved(destinations.target(link.getDestination()));
        if (destination.isEmpty()) {
            if (runs instanceof MarkdownRuns.Inserting inserting
                    && inserting.insertion().insideTemplateLink()) {
                flush();
                hyperlink = inserting.insertion().newHyperlink();
            }
            return;
        }
        flush();
        CTHyperlink created = switch (runs) {
            case MarkdownRuns.Appending appending ->
                appending.paragraph().getCTP().addNewHyperlink();
            case MarkdownRuns.Inserting inserting -> inserting.insertion().newHyperlink();
        };
        String relationshipId = runs.paragraph()
                .getPart()
                .getPackagePart()
                .addExternalRelationship(destination, XWPFRelation.HYPERLINK.getRelation())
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
        run.setStyle(styles.id(MarkdownStyle.CODE_CHARACTER));
        if (hyperlink != null && hyperlink.isSetId())
            run.setUnderline(org.apache.poi.xwpf.usermodel.UnderlinePatterns.SINGLE);
        run.setText(literal);
    }

    private XWPFRun formattedRun() {
        XWPFRun run = newRun();
        if (baseProperties != null) {
            run.getCTR().setRPr((CTRPr) baseProperties.copy());
        }
        if (hyperlink != null && hyperlink.isSetId()) {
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
