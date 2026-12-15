package org.libprunus.document.word.template;

import java.util.ArrayList;
import java.util.List;
import javax.xml.namespace.QName;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.libprunus.document.word.structure.content.WordAnchor;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordLines;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTText;

final class WordRunText {
    private static final QName TEXT = new QName(WordElement.WORD_NAMESPACE, "t");
    private static final QName BREAK = new QName(WordElement.WORD_NAMESPACE, "br");
    private static final QName SPACE = new QName("http://www.w3.org/XML/1998/namespace", "space");
    private static final String PRESERVE = "preserve";

    record Spans(String text, int[] starts) {}

    private WordRunText() {}

    static Spans spans(List<XWPFRun> runs) {
        StringBuilder text = new StringBuilder();
        int[] starts = new int[runs.size() + 1];
        for (int index = 0; index < runs.size(); index++) {
            starts[index] = text.length();
            for (CTText piece : runs.get(index).getCTR().getTArray()) {
                text.append(piece.getStringValue());
            }
        }
        starts[runs.size()] = text.length();
        return new Spans(text.toString(), starts);
    }

    /**
     * Cuts a run at strictly increasing text offsets into fragments, the first being the run itself; a child other
     * than text at an offset stays in the fragment that ends there.
     */
    static List<CTR> cut(CTR run, int[] offsets) {
        List<CTR> fragments = new ArrayList<>(offsets.length + 1);
        fragments.add(run);
        if (offsets.length == 0) {
            return fragments;
        }
        try (XmlCursor insertion = run.newCursor()) {
            insertion.toEndToken();
            insertion.toNextToken();
            for (int ignored : offsets) {
                CTR fragment = (CTR) WordAnchor.insertEmptyBefore(insertion, "r");
                if (run.isSetRPr()) {
                    fragment.setRPr((CTRPr) run.getRPr().copy());
                }
                fragments.add(fragment);
            }
        }
        int position = 0;
        int current = 0;
        for (XmlObject child : WordParagraphs.childrenOf(run)) {
            WordElement element = WordElement.of(child);
            if (element == WordElement.RUN_PROPERTIES) {
                continue;
            }
            String value = element == WordElement.TEXT ? ((CTText) child).getStringValue() : "";
            boolean text = !value.isEmpty();
            while (current < offsets.length && (text ? offsets[current] <= position : offsets[current] < position)) {
                current++;
            }
            if (!text) {
                moveToFragment(child, fragments, current);
                continue;
            }
            int taken = 0;
            int target = current;
            while (taken < value.length()) {
                int limit = target < offsets.length ? offsets[target] - position : value.length();
                int stop = Math.min(value.length(), limit);
                String piece = value.substring(taken, stop);
                if (taken == 0) {
                    cutText((CTText) child, piece, value.length());
                    moveToFragment(child, fragments, target);
                } else {
                    appendTextElement(fragments.get(target), piece);
                }
                taken = stop;
                if (stop == limit) {
                    target++;
                }
            }
            position += value.length();
        }
        return fragments;
    }

    static boolean startsWithContent(CTR run) {
        boolean content = false;
        boolean text = false;
        try (XmlCursor child = run.newCursor()) {
            boolean more = child.toFirstChild();
            while (more && !content && !text) {
                WordElement element = WordElement.of(child.getName());
                content = element.isRunContent();
                text = element == WordElement.TEXT && !child.getTextValue().isEmpty();
                more = child.toNextSibling();
            }
        }
        return content;
    }

    /** Removes the text of a fragment; the fragment goes with it unless another child is left. */
    static void removeText(CTR fragment) {
        boolean retained = false;
        for (XmlObject child : WordParagraphs.childrenOf(fragment)) {
            switch (WordElement.of(child)) {
                case TEXT, LAST_RENDERED_PAGE_BREAK -> WordParagraphs.removeXml(child);
                case RUN_PROPERTIES -> {}
                default -> retained = true;
            }
        }
        if (!retained) {
            WordParagraphs.removeXml(fragment);
        }
    }

    private static void cutText(CTText element, String piece, int whole) {
        if (piece.length() != whole) {
            element.setStringValue(piece);
            markPreserved(element);
        }
    }

    private static void moveToFragment(XmlObject child, List<CTR> fragments, int index) {
        if (index > 0) {
            try (XmlCursor from = child.newCursor();
                    XmlCursor to = fragments.get(index).newCursor()) {
                to.toEndToken();
                from.moveXml(to);
            }
        }
    }

    private static void appendTextElement(CTR fragment, String text) {
        try (XmlCursor cursor = fragment.newCursor()) {
            cursor.toEndToken();
            appendLine(cursor, text);
        }
    }

    static void appendText(CTR run, String text) {
        try (XmlCursor cursor = run.newCursor()) {
            cursor.toEndToken();
            int start = 0;
            for (int end = WordLines.terminatorFrom(text, 0); end >= 0; end = WordLines.terminatorFrom(text, start)) {
                appendLine(cursor, text.substring(start, end));
                cursor.beginElement(BREAK);
                cursor.toNextToken();
                start = WordLines.past(text, end);
            }
            appendLine(cursor, text.substring(start));
        }
    }

    private static void appendLine(XmlCursor cursor, String line) {
        if (line.isEmpty()) {
            return;
        }
        cursor.beginElement(TEXT);
        cursor.insertAttributeWithValue(SPACE, PRESERVE);
        cursor.insertChars(line);
        cursor.toNextToken();
    }

    private static void markPreserved(CTText piece) {
        try (XmlCursor cursor = piece.newCursor()) {
            if (cursor.getAttributeText(SPACE) == null) {
                cursor.toNextToken();
                cursor.insertAttributeWithValue(SPACE, PRESERVE);
            }
        }
    }
}
