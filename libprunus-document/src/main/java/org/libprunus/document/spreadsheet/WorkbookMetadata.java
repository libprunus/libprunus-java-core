package org.libprunus.document.spreadsheet;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.apache.poi.hpsf.DocumentSummaryInformation;
import org.apache.poi.hpsf.SummaryInformation;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;

// Document properties of both formats as plain group, name and value triples.
final class WorkbookMetadata {
    static final String CORE = "core";
    static final String EXTENDED = "extended";
    static final String CUSTOM = "custom";

    private WorkbookMetadata() {}

    static List<Property> read(Workbook book) {
        var properties = new ArrayList<Property>();
        if (book instanceof XSSFWorkbook xml) {
            var core = xml.getProperties().getCoreProperties();
            add(properties, CORE, "title", core.getTitle());
            add(properties, CORE, "subject", core.getSubject());
            add(properties, CORE, "creator", core.getCreator());
            add(properties, CORE, "description", core.getDescription());
            add(properties, CORE, "keywords", core.getKeywords());
            add(properties, CORE, "category", core.getCategory());
            add(properties, CORE, "lastModifiedBy", core.getLastModifiedByUser());
            add(properties, CORE, "created", instant(core.getCreated()));
            add(properties, CORE, "modified", instant(core.getModified()));
            add(properties, CORE, "revision", core.getRevision());
            var extended = xml.getProperties().getExtendedProperties();
            add(properties, EXTENDED, "application", extended.getApplication());
            add(properties, EXTENDED, "appVersion", extended.getAppVersion());
            add(properties, EXTENDED, "company", extended.getCompany());
            add(properties, EXTENDED, "manager", extended.getManager());
            add(properties, EXTENDED, "template", extended.getTemplate());
            for (var custom : xml.getProperties()
                    .getCustomProperties()
                    .getUnderlyingProperties()
                    .getPropertyList()) {
                add(properties, CUSTOM, custom.getName(), customText(custom));
            }
        } else if (book instanceof HSSFWorkbook binary) {
            SummaryInformation summary = binary.getSummaryInformation();
            if (summary != null) {
                add(properties, CORE, "title", summary.getTitle());
                add(properties, CORE, "subject", summary.getSubject());
                add(properties, CORE, "creator", summary.getAuthor());
                add(properties, CORE, "description", summary.getComments());
                add(properties, CORE, "keywords", summary.getKeywords());
                add(properties, CORE, "lastModifiedBy", summary.getLastAuthor());
                add(properties, CORE, "created", instant(summary.getCreateDateTime()));
                add(properties, CORE, "modified", instant(summary.getLastSaveDateTime()));
                add(properties, CORE, "revision", summary.getRevNumber());
            }
            DocumentSummaryInformation extended = binary.getDocumentSummaryInformation();
            if (extended != null) {
                add(properties, CORE, "category", extended.getCategory());
                add(properties, EXTENDED, "company", extended.getCompany());
                add(properties, EXTENDED, "manager", extended.getManager());
            }
        }
        return properties;
    }

    // Only the supplied keys change, in the namespace they already live in.
    static void write(XSSFWorkbook book, List<Property> requested) throws Rejected {
        var properties = book.getProperties();
        for (Property property : requested) {
            switch (property.group()) {
                case CORE -> {
                    var core = properties.getCoreProperties();
                    switch (property.name()) {
                        case "title" -> core.setTitle(property.value());
                        case "subject" -> core.setSubjectProperty(property.value());
                        case "creator" -> core.setCreator(property.value());
                        case "description" -> core.setDescription(property.value());
                        case "keywords" -> core.setKeywords(property.value());
                        case "category" -> core.setCategory(property.value());
                        case "lastModifiedBy" -> core.setLastModifiedByUser(property.value());
                        default -> throw new Rejected(Reason.ADDRESS);
                    }
                }
                case CUSTOM -> {
                    var custom = properties.getCustomProperties();
                    if (custom.contains(property.name())) {
                        var existing = custom.getProperty(property.name());
                        existing.setLpwstr(property.value());
                    } else {
                        custom.addProperty(property.name(), property.value());
                    }
                }
                default -> throw new Rejected(Reason.ADDRESS);
            }
        }
    }

    private static void add(List<Property> properties, String group, String name, @Nullable String value) {
        if (value != null && !value.isEmpty()) properties.add(new Property(group, name, value));
    }

    private static @Nullable String instant(@Nullable Date date) {
        return date == null ? null : Instant.ofEpochMilli(date.getTime()).toString();
    }

    private static String customText(
            org.openxmlformats.schemas.officeDocument.x2006.customProperties.CTProperty value) {
        if (value.isSetLpwstr()) return value.getLpwstr();
        if (value.isSetLpstr()) return value.getLpstr();
        if (value.isSetI4()) return Integer.toString(value.getI4());
        if (value.isSetR8()) return Double.toString(value.getR8());
        if (value.isSetBool()) return Boolean.toString(value.getBool());
        return value.xmlText();
    }
}
