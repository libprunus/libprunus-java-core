package org.libprunus.document.word.structure.content;

import java.util.HashMap;
import java.util.Map;
import javax.xml.namespace.QName;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.libprunus.file.OfficeFileDetector;

public enum WordElement {
    PARAGRAPH_PROPERTIES("pPr", true, false),
    RUN("r", true, false),
    PROOF_ERROR("proofErr", true, false),
    BOOKMARK_START("bookmarkStart", true, false),
    BOOKMARK_END("bookmarkEnd", true, false),
    RUN_PROPERTIES("rPr", false, true),
    TEXT("t", false, true),
    DELETED_TEXT("delText", false, false),
    INSTRUCTION_TEXT("instrText", false, false),
    DELETED_INSTRUCTION_TEXT("delInstrText", false, false),
    LAST_RENDERED_PAGE_BREAK("lastRenderedPageBreak", false, true),
    HYPERLINK("hyperlink", false, false),
    CONTROL("sdt", false, false),
    CONTROL_CONTENT("sdtContent", false, false),
    OTHER("", false, false);

    public static final String WORD_NAMESPACE = OfficeFileDetector.Kind.WORD.transitionalNamespace();
    private static final Map<String, WordElement> BY_NAME = new HashMap<>();

    static {
        for (WordElement element : values()) {
            BY_NAME.put(element.localName, element);
        }
    }

    private final String localName;
    private final boolean textOnlyInParagraph;
    private final boolean textOnlyInRun;

    WordElement(String localName, boolean textOnlyInParagraph, boolean textOnlyInRun) {
        this.localName = localName;
        this.textOnlyInParagraph = textOnlyInParagraph;
        this.textOnlyInRun = textOnlyInRun;
    }

    public static WordElement of(QName name) {
        return WORD_NAMESPACE.equals(name.getNamespaceURI()) ? BY_NAME.getOrDefault(name.getLocalPart(), OTHER) : OTHER;
    }

    public static WordElement of(XmlObject element) {
        try (XmlCursor cursor = element.newCursor()) {
            return of(cursor.getName());
        }
    }

    /** The elements of a paragraph that a placeholder may span; every other child is a barrier. */
    public boolean staysInStretch() {
        return switch (this) {
            case RUN, PROOF_ERROR, BOOKMARK_START, BOOKMARK_END -> true;
            default -> false;
        };
    }

    boolean carriesText() {
        return switch (this) {
            case TEXT, DELETED_TEXT, INSTRUCTION_TEXT, DELETED_INSTRUCTION_TEXT -> true;
            default -> false;
        };
    }

    /** A child of a run that is neither its properties, its text nor the layout hint, so removing it loses content. */
    public boolean isRunContent() {
        return !textOnlyInRun;
    }

    public static boolean holdsOnlyText(XmlObject paragraph) {
        boolean only = true;
        try (XmlCursor child = paragraph.newCursor()) {
            boolean more = child.toFirstChild();
            while (only && more) {
                WordElement element = of(child.getName());
                only = element.textOnlyInParagraph && (element != RUN || runHoldsOnlyText(child));
                more = child.toNextSibling();
            }
        }
        return only;
    }

    private static boolean runHoldsOnlyText(XmlCursor run) {
        boolean only = true;
        try (XmlCursor child = run.newCursor()) {
            boolean more = child.toFirstChild();
            while (only && more) {
                only = of(child.getName()).textOnlyInRun;
                more = child.toNextSibling();
            }
        }
        return only;
    }
}
