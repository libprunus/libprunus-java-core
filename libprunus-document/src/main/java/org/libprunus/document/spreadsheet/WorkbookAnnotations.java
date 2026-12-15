package org.libprunus.document.spreadsheet;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationConstraint.OperatorType;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Metadata;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Note;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Operator;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Validate;
import org.libprunus.document.spreadsheet.WorkbookChange.Applied;
import org.libprunus.document.spreadsheet.WorkbookChange.Context;
import org.libprunus.document.spreadsheet.WorkbookChange.Touch;

// Data validation, cell comments and document properties.
final class WorkbookAnnotations {
    private static final String LIST_SEPARATOR = ",";

    private WorkbookAnnotations() {}

    static Applied validate(Context context, Validate command) throws Rejected {
        XSSFSheet sheet =
                context.xml().getSheetAt(context.ordinal(command.range().sheet()));
        context.requireWritable(sheet);
        int ordinal = context.ordinal(command.range().sheet());
        var area = context.area(command.range().area());
        var helper = sheet.getDataValidationHelper();
        DataValidationConstraint constraint;
        try {
            constraint = switch (command.type()) {
                case LIST ->
                    command.first().startsWith("=")
                            ? helper.createFormulaListConstraint(command.first().substring(1))
                            : helper.createExplicitListConstraint(
                                    command.first().split(LIST_SEPARATOR, -1));
                case WHOLE ->
                    helper.createIntegerConstraint(
                            operator(command), command.first(), command.second().orElse(null));
                case DECIMAL ->
                    helper.createDecimalConstraint(
                            operator(command), command.first(), command.second().orElse(null));
                case DATE ->
                    helper.createDateConstraint(
                            operator(command), command.first(), command.second().orElse(null), null);
                case TEXT_LENGTH ->
                    helper.createTextLengthConstraint(
                            operator(command), command.first(), command.second().orElse(null));
                case CUSTOM -> helper.createCustomConstraint(command.first());
            };
        } catch (IllegalArgumentException invalid) {
            throw new Rejected(Reason.UNMAPPED_VALUE);
        }
        var validation = helper.createValidation(
                constraint,
                new CellRangeAddressList(
                        area.getFirstRow(), area.getLastRow(), area.getFirstColumn(), area.getLastColumn()));
        validation.setEmptyCellAllowed(command.allowBlank());
        sheet.addValidationData(validation);
        return Applied.of(
                EnumSet.noneOf(Touch.class),
                Set.of(ordinal),
                List.of(sheet.getSheetName() + "!" + area.formatAsString()));
    }

    private static int operator(Validate command) throws Rejected {
        Operator operator = command.operator().orElseThrow(() -> new Rejected(Reason.UNMAPPED_VALUE));
        boolean pair = operator == Operator.BETWEEN || operator == Operator.NOT_BETWEEN;
        if (pair != command.second().isPresent()) throw new Rejected(Reason.UNMAPPED_VALUE);
        return switch (operator) {
            case BETWEEN -> OperatorType.BETWEEN;
            case NOT_BETWEEN -> OperatorType.NOT_BETWEEN;
            case EQUAL -> OperatorType.EQUAL;
            case NOT_EQUAL -> OperatorType.NOT_EQUAL;
            case GREATER -> OperatorType.GREATER_THAN;
            case LESS -> OperatorType.LESS_THAN;
            case AT_LEAST -> OperatorType.GREATER_OR_EQUAL;
            case AT_MOST -> OperatorType.LESS_OR_EQUAL;
        };
    }

    static Applied note(Context context, Note command) throws Rejected, WorkbookCellFailure {
        XSSFSheet sheet =
                context.xml().getSheetAt(context.ordinal(command.cell().sheet()));
        context.requireWritable(sheet);
        int ordinal = context.ordinal(command.cell().sheet());
        var at = context.coordinate(command.cell().area());
        var cell = WorkbookChanges.cell(sheet, at.getRow(), at.getColumn());
        var observed = WorkbookCellFailure.observed(cell, context.values);
        try {
            if (command.text().isEmpty()) {
                cell.removeCellComment();
            } else {
                var helper = context.xml().getCreationHelper();
                ClientAnchor anchor = helper.createClientAnchor();
                anchor.setCol1(at.getColumn() + 1);
                anchor.setCol2(at.getColumn() + 3);
                anchor.setRow1(at.getRow());
                anchor.setRow2(at.getRow() + 3);
                var comment = sheet.createDrawingPatriarch().createCellComment(anchor);
                comment.setString(helper.createRichTextString(command.text().get()));
                command.author().ifPresent(comment::setAuthor);
                cell.setCellComment(comment);
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            throw new WorkbookCellFailure(new Rejected(Reason.FORMAT), observed);
        }
        return Applied.of(
                EnumSet.of(Touch.COMMENTS), Set.of(ordinal), List.of(sheet.getSheetName() + "!" + at.formatAsString()));
    }

    static Applied metadata(Context context, Metadata command) throws Rejected {
        WorkbookMetadata.write(context.xml(), command.properties());
        return Applied.of(EnumSet.of(Touch.PROPERTIES), Set.of(), List.of("metadata"));
    }
}
