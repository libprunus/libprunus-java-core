package org.libprunus.document.word.markdown.content;

import java.math.BigInteger;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFootnote;
import org.apache.poi.xwpf.usermodel.XWPFFootnotes;
import org.jspecify.annotations.Nullable;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn;

// Ids are counted here: XWPFDocument#createFootnote() rescans every note per call (quadratic), and the public
// XWPFFootnote overload of addFootnote copies the XML; only POI's `@Internal` CTFtnEdn overload wraps it live.
final class MarkdownFootnoteStore {
    private final XWPFDocument document;
    private @Nullable XWPFFootnotes notes;
    private BigInteger lastId = BigInteger.ZERO;

    MarkdownFootnoteStore(XWPFDocument document) {
        this.document = document;
    }

    XWPFFootnote create() {
        XWPFFootnotes part = notes;
        if (part == null) {
            part = document.createFootnotes();
            for (XWPFFootnote existing : part.getFootnotesList()) {
                lastId = lastId.max(existing.getId());
            }
            notes = part;
        }
        lastId = lastId.add(BigInteger.ONE);
        CTFtnEdn note = CTFtnEdn.Factory.newInstance();
        note.setType(STFtnEdn.NORMAL);
        note.setId(lastId);
        return part.addFootnote(note);
    }
}
