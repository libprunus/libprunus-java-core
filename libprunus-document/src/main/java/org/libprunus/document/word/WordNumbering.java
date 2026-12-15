package org.libprunus.document.word;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

final class WordNumbering {
    private static final int LEVELS = 9;
    private static final int PRIVATE_USE_START = 0xF000;
    private static final int PRIVATE_USE_END = 0xF0FF;
    private static final char BULLET = '•';

    record Selection(String numberId, int level) {}

    static final class Counters {
        private final Map<String, int[]> byNumber = new HashMap<>();
    }

    private final WordXml xml;
    private final WordStyles styles;
    private final Map<String, Element> abstracts = new HashMap<>();
    private final Map<String, Element> numbers = new HashMap<>();

    WordNumbering(WordXml xml, WordStyles styles, @Nullable Document document) {
        this.xml = xml;
        this.styles = styles;
        if (document == null) return;
        Element root = document.getDocumentElement();
        for (Element definition : xml.children(root, "abstractNum")) {
            abstracts.putIfAbsent(xml.attribute(definition, "abstractNumId"), definition);
        }
        for (Element number : xml.children(root, "num")) {
            numbers.putIfAbsent(xml.attribute(number, "numId"), number);
        }
    }

    Optional<Selection> selection(Element paragraph, String paragraphStyle) {
        Element properties = xml.child(paragraph, "pPr");
        Element direct = properties == null ? null : xml.child(properties, "numPr");
        Element fromStyle = styles.numbering(paragraphStyle);
        String numberId = identifier(direct, "numId", identifier(fromStyle, "numId", ""));
        String level = identifier(direct, "ilvl", identifier(fromStyle, "ilvl", ""));
        if (numberId.isEmpty() || numberId.equals("0")) return Optional.empty();
        int parsed = level.isEmpty() ? 0 : parseInteger(level);
        return Optional.of(new Selection(numberId, Math.max(0, Math.min(LEVELS - 1, parsed))));
    }

    private String identifier(@Nullable Element source, String name, String fallback) {
        Element found = source == null ? null : xml.child(source, name);
        return found == null ? fallback : xml.value(found);
    }

    private static int parseInteger(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException malformed) {
            return 0;
        }
    }

    @Nullable
    private Element level(String numberId, int level) {
        Element number = numbers.get(numberId);
        if (number == null) return null;
        String index = Integer.toString(level);
        for (Element override : xml.children(number, "lvlOverride")) {
            Element replacement = xml.child(override, "lvl");
            if (index.equals(xml.attribute(override, "ilvl")) && replacement != null) return replacement;
        }
        Element abstractLink = xml.child(number, "abstractNumId");
        Element definition = abstractLink == null ? null : abstracts.get(xml.value(abstractLink));
        if (definition == null) return null;
        for (Element candidate : xml.children(definition, "lvl")) {
            if (index.equals(xml.attribute(candidate, "ilvl"))) return candidate;
        }
        return null;
    }

    private int start(String numberId, int level) {
        Element number = numbers.get(numberId);
        if (number != null) {
            String index = Integer.toString(level);
            for (Element override : xml.children(number, "lvlOverride")) {
                Element startOverride = xml.child(override, "startOverride");
                if (index.equals(xml.attribute(override, "ilvl")) && startOverride != null) {
                    return parseInteger(xml.value(startOverride));
                }
            }
        }
        Element definition = level(numberId, level);
        Element start = definition == null ? null : xml.child(definition, "start");
        return start == null ? 1 : parseInteger(xml.value(start));
    }

    private int restart(String numberId, int level) {
        Element definition = level(numberId, level);
        Element restart = definition == null ? null : xml.child(definition, "lvlRestart");
        return restart == null ? -1 : parseInteger(xml.value(restart));
    }

    private int[] counters(Counters counters, String numberId) {
        int[] values = counters.byNumber.get(numberId);
        if (values == null) {
            values = new int[LEVELS];
            for (int level = 0; level < LEVELS; level++) values[level] = start(numberId, level) - 1;
            counters.byNumber.put(numberId, values);
        }
        return values;
    }

    String label(Selection selection, Counters counters) {
        int[] values = counters(counters, selection.numberId());
        int level = selection.level();
        values[level]++;
        for (int lower = level + 1; lower < LEVELS; lower++) {
            int restart = restart(selection.numberId(), lower);
            if (restart == 0) continue;
            if (restart < 0 || level <= restart - 1) values[lower] = start(selection.numberId(), lower) - 1;
        }
        Element definition = level(selection.numberId(), level);
        if (definition == null) return raw(selection);
        Element format = xml.child(definition, "numFmt");
        String spelling = format == null ? "decimal" : xml.value(format);
        Element text = xml.child(definition, "lvlText");
        String template = text == null ? "" : xml.value(text);
        if (spelling.equals("bullet")) return bullet(template);
        if (spelling.equals("none")) return "";
        if (!supported(spelling)) return raw(selection);
        var rendered = new StringBuilder();
        for (int index = 0; index < template.length(); index++) {
            char character = template.charAt(index);
            if (character == '%' && index + 1 < template.length() && Character.isDigit(template.charAt(index + 1))) {
                int referenced = template.charAt(index + 1) - '1';
                index++;
                if (referenced < 0 || referenced >= LEVELS) return raw(selection);
                String referencedFormat = referencedFormat(selection.numberId(), referenced, spelling, definition);
                if (!supported(referencedFormat)) return raw(selection);
                rendered.append(format(values[referenced], referencedFormat));
            } else {
                rendered.append(character);
            }
        }
        return rendered.toString();
    }

    private String referencedFormat(String numberId, int referenced, String own, Element ownDefinition) {
        if (referenced == definitionLevel(ownDefinition)) return own;
        Element other = level(numberId, referenced);
        if (other == null) return "decimal";
        if (xml.child(ownDefinition, "isLgl") != null) return "decimal";
        Element format = xml.child(other, "numFmt");
        return format == null ? "decimal" : xml.value(format);
    }

    private int definitionLevel(Element definition) {
        return parseInteger(xml.attribute(definition, "ilvl"));
    }

    private static String raw(Selection selection) {
        return "[" + selection.numberId() + "/" + selection.level() + "]";
    }

    private static String bullet(String template) {
        if (template.isEmpty()) return String.valueOf(BULLET);
        var rendered = new StringBuilder();
        for (int index = 0; index < template.length(); index++) {
            char character = template.charAt(index);
            rendered.append(character >= PRIVATE_USE_START && character <= PRIVATE_USE_END ? BULLET : character);
        }
        return rendered.toString();
    }

    private static boolean supported(String format) {
        return switch (format) {
            case "decimal", "decimalZero", "upperRoman", "lowerRoman", "upperLetter", "lowerLetter" -> true;
            default -> false;
        };
    }

    static String format(int value, String format) {
        return switch (format) {
            case "decimalZero" -> value < 10 ? "0" + value : Integer.toString(value);
            case "upperRoman" -> roman(value).toUpperCase(Locale.ROOT);
            case "lowerRoman" -> roman(value);
            case "upperLetter" -> letters(value).toUpperCase(Locale.ROOT);
            case "lowerLetter" -> letters(value);
            default -> Integer.toString(value);
        };
    }

    private static String letters(int value) {
        if (value < 1) return Integer.toString(value);
        char[] repeated = new char[(value - 1) / 26 + 1];
        Arrays.fill(repeated, (char) ('a' + (value - 1) % 26));
        return new String(repeated);
    }

    private static String roman(int value) {
        if (value < 1 || value > 3999) return Integer.toString(value);
        int[] sizes = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] symbols = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        var text = new StringBuilder();
        int remaining = value;
        for (int index = 0; index < sizes.length; index++) {
            while (remaining >= sizes[index]) {
                text.append(symbols[index]);
                remaining -= sizes[index];
            }
        }
        return text.toString();
    }
}
