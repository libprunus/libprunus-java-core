package org.libprunus.document.spreadsheet;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.file.OwnerOnlyFiles;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Column;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Input;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Output;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Precision;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.TabularRenderRequest;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.TabularRenderResult;

final class TableOutput {
    static final int CELL_CHARACTER_CAPACITY = 32_767;
    static final String DATE_PATTERN = "yyyy-mm-dd";
    static final String DATE_TIME_PATTERN = "yyyy-mm-dd hh:mm:ss";
    private static final Input MISSING = new Input.Empty();

    private TableOutput() {}

    // The one decision about how a decimal is stored: as a number, as exact text, or not at all.
    sealed interface Decision {
        record Numeric(double value) implements Decision {}

        record ExactText(String text) implements Decision {}

        record Refused() implements Decision {}
    }

    static boolean exact(BigDecimal number) {
        double rounded = number.doubleValue();
        return Double.isFinite(rounded) && new BigDecimal(rounded).compareTo(number) == 0;
    }

    static long expansion(BigDecimal number) {
        long sign = number.signum() < 0 ? 1 : 0;
        long precision = number.signum() == 0 ? 1 : number.precision();
        long scale = number.scale();
        long digits = scale <= 0 ? precision - scale : Math.max(precision + 1, scale + 2);
        return sign + digits;
    }

    static String exactText(BigDecimal number, int maximumExpansionCharacters) {
        long expanded = expansion(number);
        boolean fits = expanded <= maximumExpansionCharacters && expanded <= CELL_CHARACTER_CAPACITY;
        return fits ? number.toPlainString() : number.toString();
    }

    static Decision decide(BigDecimal number, Precision precision, int maximumExpansionCharacters) {
        if (exact(number)) return new Decision.Numeric(number.doubleValue());
        return switch (precision) {
            case EXACT_TEXT -> new Decision.ExactText(exactText(number, maximumExpansionCharacters));
            case REFUSE -> new Decision.Refused();
            case ROUND ->
                Double.isFinite(number.doubleValue())
                        ? new Decision.Numeric(number.doubleValue())
                        : new Decision.Refused();
        };
    }

    static Optional<Double> serial(String iso) {
        try {
            if (iso.indexOf('T') < 0)
                return Optional.of(DateUtil.getExcelDate(LocalDate.parse(iso).atStartOfDay()));
            return Optional.of(DateUtil.getExcelDate(LocalDateTime.parse(iso)));
        } catch (DateTimeParseException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    static boolean midnight(String iso) {
        return iso.indexOf('T') < 0 || LocalDateTime.parse(iso).toLocalTime().equals(LocalTime.MIDNIGHT);
    }

    static String dateText(String iso) {
        return iso.indexOf('T') < 0
                ? LocalDate.parse(iso).toString()
                : LocalDateTime.parse(iso).toString();
    }

    private record Planned(
            int row, int column, Input input, @Nullable Decision decision) {}

    static TabularRenderResult write(TabularRenderRequest request, int maximumExpansionCharacters, OutputStream output)
            throws IOException {
        var order = new ArrayList<Integer>();
        for (int index = 0; index < request.columns().size(); index++) order.add(index);
        order.sort(Comparator.<Integer>comparingInt(
                        index -> request.columns().get(index).order())
                .thenComparingInt(index -> index));
        var fields = new ArrayList<Column>(order.size());
        for (int index : order) fields.add(request.columns().get(index));
        var plan = new ArrayList<Planned>();
        var format = request.format();
        for (int rowIndex = 0; rowIndex < request.rows().size(); rowIndex++) {
            var values = request.rows().get(rowIndex);
            for (int column = 0; column < fields.size(); column++) {
                Input input = values.getOrDefault(fields.get(column).path(), MISSING);
                Decision decision = null;
                if (input instanceof Input.Number number) {
                    decision = decide(number.number(), format.precision(), maximumExpansionCharacters);
                    if (decision instanceof Decision.Refused) {
                        return new TabularRenderResult.Refused(Reason.PRECISION, rowIndex, fields.get(column));
                    }
                } else if (input instanceof SpreadsheetDocuments.Date date
                        && serial(date.iso()).isEmpty()) {
                    return new TabularRenderResult.Refused(Reason.UNMAPPED_VALUE, rowIndex, fields.get(column));
                }
                plan.add(new Planned(rowIndex, column, input, decision));
            }
        }
        if (format.output() == Output.CSV) {
            return csv(request, fields.size(), plan, maximumExpansionCharacters, output);
        }
        Path scratch = Files.createTempFile("table", ".bin", OwnerOnlyFiles.creationAttribute());
        Throwable primary = null;
        try {
            try (var book = new XSSFWorkbook();
                    var sink = Files.newOutputStream(scratch)) {
                var sheet = book.createSheet();
                var dateStyle = style(book, DATE_PATTERN);
                var dateTimeStyle = style(book, DATE_TIME_PATTERN);
                for (int index = 0; index < request.rows().size(); index++) sheet.createRow(index);
                for (var item : plan) {
                    var cell = sheet.getRow(item.row()).createCell(item.column());
                    set(cell, item, dateStyle, dateTimeStyle);
                }
                var core = book.getProperties().getCoreProperties();
                core.setCreated(Optional.empty());
                core.setModified(Optional.empty());
                OfficeDocumentEditing.writePackage(book::write, sink);
            }
            verify(scratch, request.rows().size(), plan);
            try (var input = Files.newInputStream(scratch)) {
                input.transferTo(output);
            }
        } catch (IOException | RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            try {
                Files.deleteIfExists(scratch);
            } catch (IOException cleanup) {
                if (primary != null) primary.addSuppressed(cleanup);
            }
        }
        return new TabularRenderResult.Written(request.rows().size());
    }

    static CellStyle style(org.apache.poi.ss.usermodel.Workbook book, String pattern) {
        var style = book.createCellStyle();
        style.setDataFormat(book.createDataFormat().getFormat(pattern));
        return style;
    }

    private static void set(Cell cell, Planned item, CellStyle dateStyle, CellStyle dateTimeStyle) {
        switch (item.input()) {
            case Input.Number ignored -> {
                switch (item.decision()) {
                    case Decision.Numeric numeric -> cell.setCellValue(numeric.value());
                    case Decision.ExactText text -> cell.setCellValue(text.text());
                    case Decision.Refused ignoredRefusal -> throw new IllegalStateException("refused before writing");
                    case null -> throw new IllegalStateException("number without decision");
                }
            }
            case Input.Text text -> cell.setCellValue(text.text());
            case Input.Flag flag -> cell.setCellValue(flag.value());
            case Input.Formula formula -> cell.setCellValue("=" + formula.expression());
            case SpreadsheetDocuments.Date date -> {
                cell.setCellValue(serial(date.iso()).orElseThrow());
                cell.setCellStyle(midnight(date.iso()) ? dateStyle : dateTimeStyle);
            }
            case Input.Empty ignored -> {}
        }
    }

    private static void verify(Path scratch, int rows, List<Planned> plan) throws IOException {
        try (var input = Files.newInputStream(scratch);
                var book = new XSSFWorkbook(input)) {
            if (book.getNumberOfSheets() != 1) throw new Rejected(Reason.SELF_CHECK);
            var sheet = book.getSheetAt(0);
            for (var item : plan) {
                var row = sheet.getRow(item.row());
                var cell = row == null ? null : row.getCell(item.column());
                if (!matches(cell, item)) throw new Rejected(Reason.SELF_CHECK);
            }
            if (rows > 0 && sheet.getLastRowNum() != rows - 1) throw new Rejected(Reason.SELF_CHECK);
        }
    }

    private static boolean matches(@Nullable Cell cell, Planned item) {
        return switch (item.input()) {
            case Input.Empty ignored -> cell == null || cell.getCellType() == CellType.BLANK;
            case Input.Number ignored ->
                cell != null
                        && switch (item.decision()) {
                            case Decision.Numeric numeric ->
                                cell.getCellType() == CellType.NUMERIC && cell.getNumericCellValue() == numeric.value();
                            case Decision.ExactText text ->
                                cell.getCellType() == CellType.STRING
                                        && cell.getStringCellValue().equals(text.text());
                            case Decision.Refused ignoredRefusal -> false;
                            case null -> false;
                        };
            case Input.Text text ->
                text.text().isEmpty()
                        ? cell == null || cell.getCellType() == CellType.BLANK || cell.getCellType() == CellType.STRING
                        : cell != null
                                && cell.getCellType() == CellType.STRING
                                && cell.getStringCellValue().equals(text.text());
            case Input.Flag flag ->
                cell != null && cell.getCellType() == CellType.BOOLEAN && cell.getBooleanCellValue() == flag.value();
            case Input.Formula formula ->
                cell != null
                        && cell.getCellType() == CellType.STRING
                        && cell.getStringCellValue().equals("=" + formula.expression());
            case SpreadsheetDocuments.Date date ->
                cell != null
                        && cell.getCellType() == CellType.NUMERIC
                        && cell.getNumericCellValue() == serial(date.iso()).orElseThrow();
        };
    }

    private static TabularRenderResult csv(
            TabularRenderRequest request,
            int columns,
            List<Planned> plan,
            int maximumExpansionCharacters,
            OutputStream output)
            throws IOException {
        var writer = new CsvWriter(output, request.format().separator());
        int position = 0;
        for (int rowIndex = 0; rowIndex < request.rows().size(); rowIndex++) {
            for (int column = 0; column < columns; column++) {
                var item = plan.get(position++);
                switch (item.input()) {
                    case Input.Text text -> writer.field(CsvWriter.Kind.TEXT, text.text());
                    case Input.Flag flag -> writer.field(CsvWriter.Kind.BOOLEAN, Boolean.toString(flag.value()));
                    case Input.Number number ->
                        writer.field(CsvWriter.Kind.NUMBER, number(number, item, request, maximumExpansionCharacters));
                    case Input.Empty ignored -> writer.field(CsvWriter.Kind.BLANK, "");
                    case Input.Formula formula -> writer.field(CsvWriter.Kind.TEXT, "=" + formula.expression());
                    case SpreadsheetDocuments.Date date -> writer.field(CsvWriter.Kind.TEXT, dateText(date.iso()));
                }
            }
            writer.endRecord();
        }
        writer.finish();
        return new TabularRenderResult.Written(request.rows().size());
    }

    private static String number(
            Input.Number number, Planned item, TabularRenderRequest request, int maximumExpansionCharacters) {
        return switch (item.decision()) {
            case Decision.Numeric numeric ->
                request.format().precision() == Precision.ROUND && !exact(number.number())
                        ? new BigDecimal(Double.toString(numeric.value())).toPlainString()
                        : exactText(number.number(), maximumExpansionCharacters);
            case Decision.ExactText text -> text.text();
            case Decision.Refused ignored -> throw new IllegalStateException("refused before writing");
            case null -> throw new IllegalStateException("number without decision");
        };
    }
}
