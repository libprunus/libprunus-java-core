package org.libprunus.document.word;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.io.output.CloseShieldOutputStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody;

// The library's only fixed entry time is a process-wide variable that writes time 0, so the package goes through a
// zip stream of ours, which the library uses as given, stamped with the local reading of a fixed instant.
final class WordOutput {
    private static final LocalDateTime ENTRY_TIME = LocalDateTime.of(1980, 1, 1, 0, 0);

    private WordOutput() {}

    static void write(XWPFDocument document, OutputStream out) throws IOException {
        completeBody(document.getDocument().getBody());
        long entryTime = ENTRY_TIME.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        try (FixedTimeZip zip = new FixedTimeZip(CloseShieldOutputStream.wrap(out), entryTime)) {
            document.write(zip);
        }
    }

    private static void completeBody(CTBody body) {
        if (body.sizeOfPArray() == 0 && body.sizeOfTblArray() == 0 && body.sizeOfSdtArray() == 0) {
            body.addNewP();
        }
    }

    private static final class FixedTimeZip extends ZipArchiveOutputStream {
        private final long entryTime;

        FixedTimeZip(OutputStream out, long entryTime) {
            super(out);
            this.entryTime = entryTime;
        }

        @Override
        public void putArchiveEntry(ZipArchiveEntry entry) throws IOException {
            entry.setTime(entryTime);
            super.putArchiveEntry(entry);
        }
    }
}
