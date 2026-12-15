package org.libprunus.document.word.output;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.function.BooleanSupplier;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.word.structure.content.WordAnchor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody;

public final class WordOutput {
    private WordOutput() {}

    public static boolean writeUnlessCancelled(XWPFDocument document, OutputStream out) throws IOException {
        return writeUnlessCancelled(document, out, () -> Thread.currentThread().isInterrupted());
    }

    public static boolean writeUnlessCancelled(XWPFDocument document, OutputStream out, BooleanSupplier stop)
            throws IOException {
        if (stop.getAsBoolean()) return false;
        try {
            write(document, new InterruptibleOutput(out, stop));
            return !stop.getAsBoolean();
        } catch (RuntimeException | IOException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof WriteCancelled) return false;
            }
            throw failure;
        }
    }

    private static final class WriteCancelled extends IOException {
        private static final long serialVersionUID = 1;
    }

    private static final class InterruptibleOutput extends FilterOutputStream {
        private final BooleanSupplier stop;

        InterruptibleOutput(OutputStream output, BooleanSupplier stop) {
            super(output);
            this.stop = stop;
        }

        @Override
        public void write(int value) throws IOException {
            if (stop.getAsBoolean()) throw new WriteCancelled();
            out.write(value);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (stop.getAsBoolean()) throw new WriteCancelled();
            out.write(bytes, offset, length);
        }
    }

    static void write(XWPFDocument document, OutputStream out) throws IOException {
        completeBody(document.getDocument().getBody());
        OfficeDocumentEditing.writePackage(document::write, out);
    }

    private static void completeBody(CTBody body) {
        if (body.sizeOfPArray() == 0 && body.sizeOfTblArray() == 0 && body.sizeOfSdtArray() == 0) {
            if (body.isSetSectPr()) {
                try (var section = body.getSectPr().newCursor()) {
                    WordAnchor.insertEmptyBefore(section, "p");
                }
            } else {
                body.addNewP();
            }
        }
    }
}
