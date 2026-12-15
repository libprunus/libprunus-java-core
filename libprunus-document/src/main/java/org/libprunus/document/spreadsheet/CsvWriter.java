package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;

// One field writer for tabular and workbook output. The first failure is kept until finish so no later write hides it.
final class CsvWriter {
    private static final String DANGEROUS_FIRST_CHARACTERS = "=+-@\t\r\n\0";
    private static final String RECORD_END = "\r\n";

    enum Kind {
        TEXT,
        NUMBER,
        BOOLEAN,
        BLANK
    }

    private final OutputStream output;
    private final char separator;
    private final java.nio.charset.CharsetEncoder encoder = StandardCharsets.UTF_8
            .newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    private long guarded;
    private long records;
    private int fieldsInRecord;
    private int widestRecord;
    private @Nullable IOException failure;

    CsvWriter(OutputStream output, char separator) {
        this.output = output;
        this.separator = separator;
    }

    long guardedFields() {
        return guarded;
    }

    long records() {
        return records;
    }

    int widestRecord() {
        return widestRecord;
    }

    void field(Kind kind, String value) throws IOException {
        if (failure != null) return;
        var field = new StringBuilder(value.length() + 3);
        if (fieldsInRecord > 0) field.append(separator);
        String text = value;
        if (kind == Kind.TEXT && !text.isEmpty() && DANGEROUS_FIRST_CHARACTERS.indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
            guarded++;
        }
        if (text.indexOf(separator) >= 0
                || text.indexOf('"') >= 0
                || text.indexOf('\r') >= 0
                || text.indexOf('\n') >= 0) {
            field.append('"').append(text.replace("\"", "\"\"")).append('"');
        } else {
            field.append(text);
        }
        fieldsInRecord++;
        emit(field);
    }

    void endRecord() throws IOException {
        if (failure != null) return;
        emit(new StringBuilder(RECORD_END));
        records++;
        widestRecord = Math.max(widestRecord, fieldsInRecord);
        fieldsInRecord = 0;
    }

    void finish() throws IOException {
        IOException first = failure;
        if (first != null) throw first;
        output.flush();
    }

    private void emit(CharSequence text) throws IOException {
        try {
            ByteBuffer bytes = encoder.encode(CharBuffer.wrap(text));
            output.write(bytes.array(), bytes.arrayOffset() + bytes.position(), bytes.remaining());
        } catch (CharacterCodingException unencodable) {
            failure = new Rejected(Reason.UNMAPPED_VALUE);
        } catch (IOException broken) {
            failure = broken;
        }
    }
}
