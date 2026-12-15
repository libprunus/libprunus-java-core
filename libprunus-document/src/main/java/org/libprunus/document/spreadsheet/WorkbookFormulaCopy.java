package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaRenderer;
import org.apache.poi.ss.formula.FormulaShifter;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Input;

final class WorkbookFormulaCopy {
    private final XSSFSheet sheet;
    private final XSSFEvaluationWorkbook parsing;
    private final int ordinal;
    private final CellAddress origin;
    private final Input.Formula seed;
    private final List<Structured> structured = new ArrayList<>();
    private final Ptg[] original;

    WorkbookFormulaCopy(XSSFSheet sheet, CellAddress origin, Input.Formula seed) throws Rejected {
        this.sheet = sheet;
        this.ordinal = sheet.getWorkbook().getSheetIndex(sheet);
        this.parsing = XSSFEvaluationWorkbook.create(sheet.getWorkbook());
        this.origin = origin;
        this.seed = seed;
        var parsed = WorkbookChanges.parseFormula(sheet.getWorkbook(), ordinal, origin.getRow(), seed.expression());
        String source = protect(seed.expression());
        if (structured.isEmpty()) {
            original = parsed;
        } else {
            try {
                original = WorkbookChanges.parseFormula(sheet.getWorkbook(), ordinal, origin.getRow(), source);
            } catch (Rejected unsupported) {
                throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
            }
        }
    }

    Input.Formula seed() {
        return seed;
    }

    Input.Formula at(CellAddress destination) throws Rejected {
        if (origin.equals(destination)) return seed;
        var version = sheet.getWorkbook().getSpreadsheetVersion();
        String name = sheet.getSheetName();
        try {
            var tokens = new Ptg[original.length];
            for (int index = 0; index < tokens.length; index++) tokens[index] = original[index].copy();
            int rows = destination.getRow() - origin.getRow();
            int columns = destination.getColumn() - origin.getColumn();
            boolean changed = false;
            if (rows != 0) {
                changed = FormulaShifter.createForRowCopy(
                                ordinal, name, origin.getRow(), origin.getRow(), rows, version)
                        .adjustFormula(tokens, ordinal);
            }
            if (columns != 0) {
                changed |= FormulaShifter.createForColumnCopy(
                                ordinal, name, origin.getColumn(), origin.getColumn(), columns, version)
                        .adjustFormula(tokens, ordinal);
            }
            if (!changed) return seed;
            String result = FormulaRenderer.toFormulaString(parsing, tokens);
            for (var part : structured) {
                int start = result.indexOf(part.literal());
                if (start < 0) throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
                result = result.substring(0, start)
                        + part.text()
                        + result.substring(start + part.literal().length());
            }
            return new Input.Formula(result);
        } catch (FormulaParseException | IllegalArgumentException | IllegalStateException unsupported) {
            throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
        }
    }

    private record Structured(String literal, String text) {}

    // POI resolves a structured operand to a fixed area during parsing. Keep its spelling for destination parsing.
    private String protect(String expression) throws Rejected {
        if (expression.indexOf('[') < 0) return expression;
        var copy = new StringBuilder();
        int start = 0;
        int index = 0;
        int sequence = 0;
        while (index < expression.length()) {
            char current = expression.charAt(index);
            if (current == '"' || current == '\'') {
                index = quoted(expression, index, current);
            } else if (current == '[') {
                int end = brackets(expression, index);
                int name = index;
                while (name > start && identifier(expression.charAt(name - 1))) name--;
                if (name < index) {
                    String literal;
                    do {
                        literal = "\"__structured" + sequence++ + "\"";
                    } while (expression.contains(literal));
                    structured.add(new Structured(literal, expression.substring(name, end)));
                    copy.append(expression, start, name).append(literal);
                    start = end;
                }
                index = end;
            } else {
                index++;
            }
        }
        return copy.append(expression, start, expression.length()).toString();
    }

    private static boolean identifier(char character) {
        return Character.isLetterOrDigit(character) || character == '_' || character == '.' || character == '\\';
    }

    private static int quoted(String expression, int begin, char quote) throws Rejected {
        int index = begin + 1;
        while (index < expression.length()) {
            if (expression.charAt(index++) != quote) continue;
            if (index == expression.length() || expression.charAt(index) != quote) return index;
            index++;
        }
        throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
    }

    private static int brackets(String expression, int begin) throws Rejected {
        int depth = 0;
        for (int index = begin; index < expression.length(); index++) {
            switch (expression.charAt(index)) {
                case '\'' -> index++;
                case '[' -> depth++;
                case ']' -> {
                    if (--depth == 0) return index + 1;
                }
                default -> {}
            }
        }
        throw new Rejected(Reason.UNSUPPORTED_DEPENDENCY);
    }
}
