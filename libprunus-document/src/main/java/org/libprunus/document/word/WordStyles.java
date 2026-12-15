package org.libprunus.document.word;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

final class WordStyles {
    private static final int MAXIMUM_CHAIN = 64;
    private static final String HEADING_PREFIX = "heading ";

    record Style(String id, String name, String type, String basedOn, Element element) {}

    private final WordXml xml;
    private final Map<String, Style> styles = new LinkedHashMap<>();
    private final String defaultParagraph;
    private final @Nullable Element defaultRunProperties;

    WordStyles(WordXml xml, @Nullable Document document) {
        this.xml = xml;
        String defaultId = "";
        Element defaults = null;
        if (document != null) {
            Element root = document.getDocumentElement();
            Element docDefaults = xml.child(root, "docDefaults");
            if (docDefaults != null) {
                Element runDefaults = xml.child(docDefaults, "rPrDefault");
                if (runDefaults != null) defaults = xml.child(runDefaults, "rPr");
            }
            for (Element style : xml.children(root, "style")) {
                String id = xml.attribute(style, "styleId");
                String type = xml.attribute(style, "type");
                Element name = xml.child(style, "name");
                Element base = xml.child(style, "basedOn");
                styles.putIfAbsent(id, new Style(id, xml.value(name), type, xml.value(base), style));
                if ("paragraph".equals(type) && defaultId.isEmpty() && xml.hasAttribute(style, "default")) {
                    if (WordXml.booleanValue(xml.attribute(style, "default"))) defaultId = id;
                }
            }
        }
        defaultParagraph = defaultId;
        defaultRunProperties = defaults;
    }

    String defaultParagraphStyle() {
        return defaultParagraph;
    }

    String nameOf(String id) {
        Style style = styles.get(id);
        return style == null || style.name().isEmpty() ? id : style.name();
    }

    @Nullable
    String paragraphStyleId(String requested) {
        Style exact = styles.get(requested);
        if (exact != null && "paragraph".equals(exact.type())) return exact.id();
        String folded = requested.toLowerCase(Locale.ROOT);
        for (Style style : styles.values()) {
            if ("paragraph".equals(style.type())
                    && style.name().toLowerCase(Locale.ROOT).equals(folded)) {
                return style.id();
            }
        }
        return null;
    }

    List<String> paragraphCandidates() {
        var names = new ArrayList<String>();
        for (Style style : styles.values()) {
            if ("paragraph".equals(style.type())) names.add(style.name().isEmpty() ? style.id() : style.name());
        }
        return names;
    }

    private List<Style> chain(String id) {
        var chain = new ArrayList<Style>();
        Set<String> seen = new HashSet<>();
        String current = id;
        while (!current.isEmpty() && chain.size() < MAXIMUM_CHAIN && seen.add(current)) {
            Style style = styles.get(current);
            if (style == null) break;
            chain.add(style);
            current = style.basedOn();
        }
        return chain;
    }

    @Nullable
    private Element inStyle(String styleId, String container, String property) {
        for (Style style : chain(styleId)) {
            Element properties = xml.child(style.element(), container);
            if (properties == null) continue;
            Element found = xml.child(properties, property);
            if (found != null) return found;
        }
        return null;
    }

    OptionalInt outlineLevel(String paragraphStyleId) {
        String id = paragraphStyleId.isEmpty() ? defaultParagraph : paragraphStyleId;
        Element level = inStyle(id, "pPr", "outlineLvl");
        if (level != null) return parse(xml.attribute(level, "val"));
        for (Style style : chain(id)) {
            String folded = style.name().toLowerCase(Locale.ROOT);
            if (!folded.startsWith(HEADING_PREFIX)) continue;
            OptionalInt number = parse(folded.substring(HEADING_PREFIX.length()));
            if (number.isPresent() && number.getAsInt() > 0) return OptionalInt.of(number.getAsInt() - 1);
        }
        return OptionalInt.empty();
    }

    @Nullable
    Element numbering(String paragraphStyleId) {
        String id = paragraphStyleId.isEmpty() ? defaultParagraph : paragraphStyleId;
        return inStyle(id, "pPr", "numPr");
    }

    @Nullable
    Element runProperty(@Nullable Element direct, String characterStyle, String paragraphStyle, String property) {
        if (direct != null) {
            Element found = xml.child(direct, property);
            if (found != null) return found;
        }
        Element fromCharacter = inStyle(characterStyle, "rPr", property);
        if (fromCharacter != null) return fromCharacter;
        String paragraph = paragraphStyle.isEmpty() ? defaultParagraph : paragraphStyle;
        Element fromParagraph = inStyle(paragraph, "rPr", property);
        if (fromParagraph != null) return fromParagraph;
        return defaultRunProperties == null ? null : xml.child(defaultRunProperties, property);
    }

    private static OptionalInt parse(String value) {
        try {
            return OptionalInt.of(Integer.parseInt(value.trim()));
        } catch (NumberFormatException malformed) {
            return OptionalInt.empty();
        }
    }
}
