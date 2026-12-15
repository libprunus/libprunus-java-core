package org.libprunus.document.spreadsheet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Color;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeIdentities;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Decoration;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;

// Cell styles judged by their complete effective properties, never by object identity or a few fields.
final class WorkbookStyles {
    private static final int HEX_RADIX = 16;
    private static final int RGB_LENGTH = 6;
    private static final String FORMAT_GROUP = "format";

    private WorkbookStyles() {}

    record Patch(
            Optional<String> format,
            Optional<Boolean> bold,
            Optional<Boolean> italic,
            Optional<String> fontColor,
            Optional<Short> indexedFontColor,
            Optional<String> fillColor,
            Optional<String> alignment,
            Optional<Boolean> wrap,
            Optional<String> border) {
        static Patch of(Decoration decoration) {
            return new Patch(
                    decoration.format(),
                    decoration.bold(),
                    decoration.italic(),
                    decoration.fontColor(),
                    Optional.empty(),
                    decoration.fillColor(),
                    decoration.alignment(),
                    decoration.wrap(),
                    decoration.border());
        }
    }

    // Everything that makes two styles interchangeable for a reader.
    private record Spec(
            String format,
            String fontName,
            short fontHeight,
            boolean bold,
            boolean italic,
            byte underline,
            boolean strikeout,
            String fontColor,
            String fill,
            String pattern,
            String alignment,
            boolean wrap,
            String borders,
            boolean locked,
            boolean hidden) {
        static Spec of(Workbook book, CellStyle style) {
            Font font = book.getFontAt(style.getFontIndex());
            Color fill = style.getFillForegroundColorColor();
            return new Spec(
                    style.getDataFormatString(),
                    font.getFontName(),
                    font.getFontHeight(),
                    font.getBold(),
                    font.getItalic(),
                    font.getUnderline(),
                    font.getStrikeout(),
                    WorkbookStyles.fontColor(font),
                    fill == null ? "" : color(fill),
                    style.getFillPattern().name(),
                    style.getAlignment().name(),
                    style.getWrapText(),
                    WorkbookStyles.borders(
                            style.getBorderTop(),
                            style.getBorderBottom(),
                            style.getBorderLeft(),
                            style.getBorderRight()),
                    style.getLocked(),
                    style.getHidden());
        }

        Spec patched(Patch patch) {
            return new Spec(
                    patch.format().orElse(format),
                    fontName,
                    fontHeight,
                    patch.bold().orElse(bold),
                    patch.italic().orElse(italic),
                    underline,
                    strikeout,
                    patch.fontColor()
                            .map(WorkbookStyles::hex)
                            .orElse(patch.indexedFontColor()
                                    .map(index -> "indexed:" + index)
                                    .orElse(fontColor)),
                    patch.fillColor().map(WorkbookStyles::hex).orElse(fill),
                    patch.fillColor().isPresent() ? FillPatternType.SOLID_FOREGROUND.name() : pattern,
                    patch.alignment().map(WorkbookStyles::alignmentName).orElse(alignment),
                    patch.wrap().orElse(wrap),
                    patch.border()
                            .map(WorkbookStyles::borderName)
                            .map(line -> WorkbookStyles.borders(line, line, line, line))
                            .orElse(borders),
                    locked,
                    hidden);
        }

        String signature() {
            return OfficeIdentities.framed(
                    format,
                    fontName,
                    Short.toString(fontHeight),
                    Boolean.toString(bold),
                    Boolean.toString(italic),
                    Byte.toString(underline),
                    Boolean.toString(strikeout),
                    fontColor,
                    fill,
                    pattern,
                    alignment,
                    Boolean.toString(wrap),
                    borders,
                    Boolean.toString(locked),
                    Boolean.toString(hidden));
        }
    }

    private static String borders(Object top, Object bottom, Object left, Object right) {
        return OfficeIdentities.framed(name(top), name(bottom), name(left), name(right));
    }

    private static String name(Object border) {
        return border instanceof BorderStyle style ? style.name() : border.toString();
    }

    static String signature(Workbook book, CellStyle style) {
        return Spec.of(book, style).signature();
    }

    static List<Property> properties(Workbook book, CellStyle style) {
        Spec spec = Spec.of(book, style);
        var properties = new ArrayList<Property>();
        properties.add(new Property(FORMAT_GROUP, "numberFormat", spec.format()));
        properties.add(new Property(FORMAT_GROUP, "bold", Boolean.toString(spec.bold())));
        properties.add(new Property(FORMAT_GROUP, "italic", Boolean.toString(spec.italic())));
        properties.add(new Property(FORMAT_GROUP, "fontColor", spec.fontColor()));
        if (!spec.fill().isEmpty()) properties.add(new Property(FORMAT_GROUP, "fillColor", spec.fill()));
        properties.add(new Property(FORMAT_GROUP, "alignment", spec.alignment().toLowerCase(Locale.ROOT)));
        properties.add(new Property(FORMAT_GROUP, "wrap", Boolean.toString(spec.wrap())));
        properties.add(
                new Property(FORMAT_GROUP, "border", style.getBorderTop().name().toLowerCase(Locale.ROOT)));
        properties.add(new Property(FORMAT_GROUP, "locked", Boolean.toString(spec.locked())));
        return properties;
    }

    static String color(Color color) {
        if (color instanceof XSSFColor xml) {
            byte[] rgb = xml.getRGB();
            if (rgb != null && rgb.length == 3) {
                return String.format("#%02X%02X%02X", rgb[0] & 0xff, rgb[1] & 0xff, rgb[2] & 0xff);
            }
            if (xml.isIndexed()) return "indexed:" + xml.getIndexed();
            if (xml.isThemed()) return "theme:" + xml.getTheme();
            return "auto";
        }
        return "";
    }

    private static String fontColor(Font font) {
        if (font instanceof XSSFFont xml) {
            XSSFColor color = xml.getXSSFColor();
            return color == null ? "auto" : color(color);
        }
        return "indexed:" + font.getColor();
    }

    private static String hex(String spelled) {
        String digits = spelled.startsWith("#") ? spelled.substring(1) : spelled;
        if (digits.length() != RGB_LENGTH) throw new IllegalArgumentException("color");
        Integer.parseInt(digits, HEX_RADIX);
        return "#" + digits.toUpperCase(Locale.ROOT);
    }

    private static String alignmentName(String spelled) {
        return HorizontalAlignment.valueOf(spelled.toUpperCase(Locale.ROOT)).name();
    }

    private static String borderName(String spelled) {
        return BorderStyle.valueOf(spelled.toUpperCase(Locale.ROOT)).name();
    }

    // Built once per workbook; a lookup reuses a matching definition and only a miss clones the base style.
    static final class Index {
        private final XSSFWorkbook book;
        private final Map<String, CellStyle> bySignature = new HashMap<>();

        Index(XSSFWorkbook book) {
            this.book = book;
            for (int position = 0; position < book.getNumCellStyles(); position++) {
                CellStyle style = book.getCellStyleAt(position);
                bySignature.putIfAbsent(signature(book, style), style);
            }
        }

        CellStyle derive(CellStyle base, Patch patch) throws Rejected {
            Spec desired;
            try {
                desired = Spec.of(book, base).patched(patch);
            } catch (IllegalArgumentException invalid) {
                throw new Rejected(Reason.STYLE);
            }
            CellStyle reused = bySignature.get(desired.signature());
            if (reused != null) return reused;
            var created = book.createCellStyle();
            created.cloneStyleFrom(base);
            patch.format()
                    .ifPresent(pattern ->
                            created.setDataFormat(book.createDataFormat().getFormat(pattern)));
            Spec current = Spec.of(book, created);
            if (current.bold() != desired.bold()
                    || current.italic() != desired.italic()
                    || !current.fontColor().equals(desired.fontColor())) {
                created.setFont(font(base, desired));
            }
            patch.fillColor().ifPresent(rgb -> {
                created.setFillForegroundColor(new XSSFColor(rgbBytes(rgb), null));
                created.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            });
            patch.alignment()
                    .ifPresent(spelled ->
                            created.setAlignment(HorizontalAlignment.valueOf(spelled.toUpperCase(Locale.ROOT))));
            patch.wrap().ifPresent(created::setWrapText);
            patch.border().ifPresent(spelled -> {
                BorderStyle line = BorderStyle.valueOf(spelled.toUpperCase(Locale.ROOT));
                created.setBorderTop(line);
                created.setBorderBottom(line);
                created.setBorderLeft(line);
                created.setBorderRight(line);
            });
            bySignature.putIfAbsent(signature(book, created), created);
            return created;
        }

        private Font font(CellStyle base, Spec desired) {
            Font original = book.getFontAt(base.getFontIndex());
            for (int position = 0; position < book.getNumberOfFonts(); position++) {
                Font existing = book.getFontAt(position);
                if (existing.getFontName().equals(original.getFontName())
                        && existing.getFontHeight() == original.getFontHeight()
                        && existing.getBold() == desired.bold()
                        && existing.getItalic() == desired.italic()
                        && existing.getUnderline() == original.getUnderline()
                        && existing.getStrikeout() == original.getStrikeout()
                        && fontColor(existing).equals(desired.fontColor())) {
                    return existing;
                }
            }
            var font = book.createFont();
            font.setFontName(original.getFontName());
            font.setFontHeight(original.getFontHeight());
            font.setBold(desired.bold());
            font.setItalic(desired.italic());
            font.setUnderline(original.getUnderline());
            font.setStrikeout(original.getStrikeout());
            if (desired.fontColor().startsWith("#")) {
                font.setColor(new XSSFColor(rgbBytes(desired.fontColor()), null));
            } else if (desired.fontColor().startsWith("indexed:")) {
                font.setColor(Short.parseShort(desired.fontColor().substring("indexed:".length())));
            }
            return font;
        }

        private static byte[] rgbBytes(String spelled) {
            String digits = hex(spelled).substring(1);
            return new byte[] {
                (byte) Integer.parseInt(digits.substring(0, 2), HEX_RADIX),
                (byte) Integer.parseInt(digits.substring(2, 4), HEX_RADIX),
                (byte) Integer.parseInt(digits.substring(4, 6), HEX_RADIX)
            };
        }
    }
}
