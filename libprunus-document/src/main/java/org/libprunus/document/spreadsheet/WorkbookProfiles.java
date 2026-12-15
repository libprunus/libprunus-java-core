package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.WorkbookInspecting.ExtraProfile;

// Defined names and tables described beside the sheets in the workbook view.
final class WorkbookProfiles {
    private static final String WORKBOOK_SCOPE = "workbook";

    private WorkbookProfiles() {}

    static List<ExtraProfile> extras(Workbook book) {
        var profiles = new ArrayList<ExtraProfile>();
        for (var name : book.getAllNames()) {
            int sheet = name.getSheetIndex();
            OptionalInt scope = sheet < 0 ? OptionalInt.empty() : OptionalInt.of(sheet);
            profiles.add(new ExtraProfile(
                    WorkbookIdentities.nameSlot(scope, name.getNameName()),
                    name.getNameName(),
                    List.of(
                            new Property("name", "refersTo", name.getRefersToFormula()),
                            new Property("name", "scope", sheet < 0 ? WORKBOOK_SCOPE : book.getSheetName(sheet)))));
        }
        for (int ordinal = 0; ordinal < book.getNumberOfSheets(); ordinal++) {
            if (!(book.getSheetAt(ordinal) instanceof XSSFSheet sheet)) continue;
            var tables = sheet.getTables();
            for (int index = 0; index < tables.size(); index++) {
                var table = tables.get(index);
                profiles.add(new ExtraProfile(
                        WorkbookIdentities.tableSlot(ordinal, index),
                        table.getName(),
                        List.of(
                                new Property(
                                        "table",
                                        "reference",
                                        table.getCellReferences().formatAsString()),
                                new Property("table", "displayName", table.getDisplayName()),
                                new Property("table", "sheet", sheet.getSheetName()))));
            }
        }
        return profiles;
    }
}
