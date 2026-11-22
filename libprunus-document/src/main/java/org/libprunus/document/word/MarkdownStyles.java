package org.libprunus.document.word;

import java.math.BigInteger;
import org.apache.poi.xwpf.usermodel.VerticalAlign;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.jspecify.annotations.Nullable;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrGeneral;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;

final class MarkdownStyles {
    static final String MONOSPACE_FONT = "Consolas";
    private static final int[] HEADING_HALF_POINTS = {32, 26, 24, 22, 20, 20};
    static final int HEADING_LEVELS = HEADING_HALF_POINTS.length;
    private static final int HEADING_UI_PRIORITY = 9;
    private static final String HEADING_NAME_PREFIX = "heading ";

    private final XWPFDocument document;
    private final @Nullable String[] namedIds = new String[MarkdownStyle.values().length];
    private final boolean[] namedResolved = new boolean[MarkdownStyle.values().length];
    private final @Nullable String[] headingIds = new String[HEADING_LEVELS];

    MarkdownStyles(XWPFDocument document) {
        this.document = document;
    }

    @Nullable
    String id(MarkdownStyle style) {
        int slot = style.ordinal();
        if (!namedResolved[slot]) {
            XWPFStyles styles = document.getStyles();
            XWPFStyle found = styles == null ? null : styles.getStyleWithName(style.styleName());
            namedIds[slot] = found == null ? null : found.getStyleId();
            namedResolved[slot] = true;
        }
        return namedIds[slot];
    }

    XWPFRun markAsReference(XWPFRun run) {
        String style = id(MarkdownStyle.FOOTNOTE_REFERENCE);
        if (style == null) {
            run.setSubscript(VerticalAlign.SUPERSCRIPT);
        } else {
            run.setStyle(style);
        }
        return run;
    }

    void markAsLink(XWPFRun run) {
        String style = id(MarkdownStyle.HYPERLINK);
        if (style != null) {
            run.setStyle(style);
        }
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
        XWPFStyle found = styles.getStyleWithName(name);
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
