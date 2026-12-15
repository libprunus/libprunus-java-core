package org.libprunus.document.spreadsheet;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Locale;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Value;

// Typed cell values shared by the in-memory and the event readers, so both give the same answer for the same cell.
final class CellValues {
    static final Value EMPTY = new Value(Kind.EMPTY, "", "");
    private static final int FIRST_INVALID_SERIAL = 60;

    private final DataFormatter formatter = new DataFormatter(Locale.ROOT);
    private boolean date1904;

    boolean date1904() {
        return date1904;
    }

    void date1904(boolean value) {
        date1904 = value;
    }

    static Value literal(Kind kind, String text) {
        return new Value(kind, text, text);
    }

    static Value error(int code) {
        return literal(Kind.ERROR, FormulaError.forInt(code).getString());
    }

    static String plain(double number) {
        return BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }

    Value number(double number, int format, @Nullable String pattern) {
        String raw = plain(number);
        if (pattern != null && DateUtil.isADateFormat(format, pattern) && DateUtil.isValidExcelDate(number)) {
            if (!date1904 && Math.floor(number) == FIRST_INVALID_SERIAL) return literal(Kind.INVALID_DATE, raw);
            var date = DateUtil.getLocalDateTime(number, date1904);
            return new Value(
                    Kind.DATE,
                    raw,
                    date.toLocalTime().equals(LocalTime.MIDNIGHT)
                            ? date.toLocalDate().toString()
                            : date.toString());
        }
        return new Value(
                Kind.NUMBER,
                raw,
                pattern == null ? raw : formatter.formatRawCellContents(number, format, pattern, date1904));
    }
}
