package org.libprunus.document.word.markdown.content;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFootnote;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.xmlbeans.XmlCursor;
import org.libprunus.document.word.structure.content.WordAnchor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl;

sealed interface MarkdownSink {
    XWPFParagraph newParagraph();

    XWPFTable newTable();

    final class AppendingToDocument implements MarkdownSink {
        private final XWPFDocument document;

        AppendingToDocument(XWPFDocument document) {
            this.document = document;
        }

        @Override
        public XWPFParagraph newParagraph() {
            var section = document.getDocument().getBody().getSectPr();
            if (section == null) return document.createParagraph();
            try (XmlCursor beforeSection = section.newCursor()) {
                return new XWPFParagraph((CTP) WordAnchor.insertEmptyBefore(beforeSection, "p"), document);
            }
        }

        @Override
        public XWPFTable newTable() {
            var section = document.getDocument().getBody().getSectPr();
            if (section == null) return document.createTable();
            try (XmlCursor beforeSection = section.newCursor()) {
                return new XWPFTable((CTTbl) WordAnchor.insertEmptyBefore(beforeSection, "tbl"), document);
            }
        }
    }

    final class Insertion implements MarkdownSink, AutoCloseable {
        private final WordBlockInsertion insertion;
        private int blocksWritten;

        Insertion(XWPFParagraph placeholder) {
            this.insertion = new WordBlockInsertion(placeholder);
        }

        @Override
        public XWPFParagraph newParagraph() {
            blocksWritten++;
            return insertion.newParagraph();
        }

        @Override
        public XWPFTable newTable() {
            blocksWritten++;
            return insertion.newTable();
        }

        /** Markdown that writes no block leaves the emptied placeholder, as an empty value does. */
        void removePlaceholder() {
            if (blocksWritten == 0) {
                insertion.emptyPlaceholder();
            } else {
                insertion.removePlaceholder();
            }
        }

        @Override
        public void close() {
            insertion.close();
        }
    }

    // Written as XML like every other sink: the library's lists of a footnote's blocks are never updated.
    final class Footnote implements MarkdownSink {
        private final XWPFFootnote footnote;
        private final CTFtnEdn note;
        private final MarkdownStyles styles;

        Footnote(XWPFFootnote footnote, MarkdownStyles styles) {
            this.footnote = footnote;
            this.note = footnote.getCTFtnEdn();
            this.styles = styles;
        }

        @Override
        public XWPFParagraph newParagraph() {
            boolean first = !holdsParagraph();
            XWPFParagraph paragraph = new XWPFParagraph(note.addNewP(), footnote);
            if (first) {
                styles.markAsReference(paragraph.createRun()).getCTR().addNewFootnoteRef();
                paragraph.createRun().setText(" ");
            }
            return paragraph;
        }

        @Override
        public XWPFTable newTable() {
            if (!holdsParagraph()) {
                newParagraph();
            }
            return new XWPFTable(note.addNewTbl(), footnote);
        }

        void finish() {
            if (!holdsParagraph() || endsWithTable()) {
                newParagraph();
            }
        }

        // newTable writes a paragraph first, so a footnote that holds any block holds a paragraph.
        private boolean holdsParagraph() {
            return note.sizeOfPArray() > 0;
        }

        private boolean endsWithTable() {
            try (XmlCursor last = note.newCursor()) {
                last.toLastChild();
                return last.getObject() instanceof CTTbl;
            }
        }
    }
}
