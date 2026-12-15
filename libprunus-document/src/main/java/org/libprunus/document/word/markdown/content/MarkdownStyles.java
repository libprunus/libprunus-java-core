package org.libprunus.document.word.markdown.content;

import java.math.BigInteger;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.jspecify.annotations.Nullable;
import org.openxmlformats.schemas.officeDocument.x2006.sharedTypes.STVerticalAlignRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrGeneral;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STUnderline;

final class MarkdownStyles {
    static final String MONOSPACE_FONT = "Consolas";
    private static final int[] HEADING_HALF_POINTS = {32, 26, 24, 22, 20, 20};
    static final int HEADING_LEVELS = HEADING_HALF_POINTS.length;
    private static final int HEADING_UI_PRIORITY = 9;
    private static final String HEADING_NAME_PREFIX = "heading ";

    private final XWPFDocument document;
    private final @Nullable String[] namedIds = new String[MarkdownStyle.values().length];
    private final @Nullable String[] headingIds = new String[HEADING_LEVELS];

    MarkdownStyles(XWPFDocument document) {
        this.document = document;
    }

    String id(MarkdownStyle style) {
        int slot = style.ordinal();
        String id = namedIds[slot];
        if (id == null) {
            XWPFStyles styles = document.createStyles();
            XWPFStyle found = named(styles, style.styleName(), style.type);
            if (found == null) {
                String preferred = switch (style) {
                    case FOOTNOTE_REFERENCE -> "FootnoteReference";
                    case FOOTNOTE_TEXT -> "FootnoteText";
                    default -> style.styleName().replace(" ", "");
                };
                CTStyle definition = define(styles, style.type, new StyleIdentity(style.styleName(), preferred));
                configure(style, definition);
                styles.addStyle(new XWPFStyle(definition, styles));
                id = definition.getStyleId();
            } else {
                id = found.getStyleId();
            }
            namedIds[slot] = id;
        }
        return id;
    }

    private static @Nullable XWPFStyle named(XWPFStyles styles, String name, STStyleType.Enum type) {
        for (XWPFStyle candidate : styles.getStyles()) {
            if (name.equals(candidate.getName()) && type.equals(candidate.getType())) return candidate;
        }
        return null;
    }

    private static void configure(MarkdownStyle style, CTStyle definition) {
        switch (style) {
            case CODE_CHARACTER, CODE_PARAGRAPH -> {
                var fonts = definition.addNewRPr().addNewRFonts();
                fonts.setAscii(MONOSPACE_FONT);
                fonts.setHAnsi(MONOSPACE_FONT);
            }
            case HYPERLINK -> definition.addNewRPr().addNewU().setVal(STUnderline.SINGLE);
            case FOOTNOTE_REFERENCE -> definition.addNewRPr().addNewVertAlign().setVal(STVerticalAlignRun.SUPERSCRIPT);
            case TABLE_HEADER -> definition.addNewRPr().addNewB();
            case TABLE -> {
                var borders = definition.addNewTblPr().addNewTblBorders();
                borders.addNewTop().setVal(STBorder.SINGLE);
                borders.addNewBottom().setVal(STBorder.SINGLE);
                borders.addNewLeft().setVal(STBorder.SINGLE);
                borders.addNewRight().setVal(STBorder.SINGLE);
                borders.addNewInsideH().setVal(STBorder.SINGLE);
                borders.addNewInsideV().setVal(STBorder.SINGLE);
            }
            case QUOTE, LIST_PARAGRAPH, FOOTNOTE_TEXT, TASK_MARKER -> {}
        }
    }

    XWPFRun markAsReference(XWPFRun run) {
        run.setStyle(id(MarkdownStyle.FOOTNOTE_REFERENCE));
        return run;
    }

    void markAsLink(XWPFRun run) {
        run.setStyle(id(MarkdownStyle.HYPERLINK));
    }

    String heading(int level) {
        String id = headingIds[level - 1];
        if (id == null) {
            id = resolveHeading(level);
            headingIds[level - 1] = id;
        }
        return id;
    }

    private record StyleIdentity(String name, String preferredId) {}

    private static CTStyle define(XWPFStyles styles, STStyleType.Enum type, StyleIdentity identity) {
        CTStyle definition = CTStyle.Factory.newInstance();
        definition.setType(type);
        definition.setStyleId(uniqueId(styles, identity.preferredId()));
        definition.addNewName().setVal(identity.name());
        return definition;
    }

    private String resolveHeading(int level) {
        XWPFStyles styles = document.createStyles();
        String name = HEADING_NAME_PREFIX + level;
        XWPFStyle found = named(styles, name, STStyleType.PARAGRAPH);
        if (found != null) {
            return found.getStyleId();
        }
        CTStyle definition = define(styles, STStyleType.PARAGRAPH, new StyleIdentity(name, "Heading" + level));
        definition.addNewUiPriority().setVal(BigInteger.valueOf(HEADING_UI_PRIORITY));
        definition.addNewQFormat();
        CTPPrGeneral paragraphProperties = definition.addNewPPr();
        paragraphProperties.addNewKeepNext();
        paragraphProperties.addNewOutlineLvl().setVal(BigInteger.valueOf(level - 1L));
        CTRPr runProperties = definition.addNewRPr();
        runProperties.addNewB();
        runProperties.addNewSz().setVal(BigInteger.valueOf(HEADING_HALF_POINTS[level - 1]));
        styles.addStyle(new XWPFStyle(definition, styles));
        return definition.getStyleId();
    }

    private static String uniqueId(XWPFStyles styles, String preferred) {
        String candidate = preferred;
        int suffix = 1;
        while (styles.styleExist(candidate)) {
            candidate = preferred + "-" + suffix++;
        }
        return candidate;
    }
}
