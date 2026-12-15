package org.libprunus.document.word.body;

import static org.libprunus.document.word.body.BodyTraversal.undetermined;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.body.BodyTraversal.Item;
import org.libprunus.document.word.body.WordNumberingVisibility.Selection;
import org.w3c.dom.Element;

final class WordEffectiveVisibility {
    private enum StyleKind {
        PARAGRAPH("paragraph"),
        CHARACTER("character"),
        TABLE("table"),
        NUMBERING("numbering"),
        OTHER("");

        private static final Map<String, StyleKind> BY_SPELLING = Arrays.stream(values())
                .collect(Collectors.toUnmodifiableMap(kind -> kind.spelling, Function.identity()));

        private final String spelling;

        StyleKind(String spelling) {
            this.spelling = spelling;
        }

        static StyleKind parse(String spelling) {
            return BY_SPELLING.getOrDefault(spelling, OTHER);
        }
    }

    private record Style(
            StyleKind kind,
            String base,
            boolean toggle,
            int defined,
            int conditional,
            Bands bands,
            Selection numbering) {}

    private record Effect(boolean toggle, int defined, int conditional, Bands bands, Selection numbering) {
        private static final Effect EMPTY = new Effect(false, 0, 0, new Bands(1, 1), Selection.EMPTY);

        Effect then(Style style) {
            return new Effect(
                    toggle ^ style.toggle(),
                    defined | style.defined(),
                    conditional ^ style.conditional(),
                    bands.override(style.bands()),
                    numbering.override(style.numbering()));
        }
    }

    record Bands(int rows, int columns) {
        Bands override(Bands value) {
            return new Bands(value.rows == 0 ? rows : value.rows, value.columns == 0 ? columns : value.columns);
        }
    }

    private final BodyTraversal traversal;
    private final Map<String, Style> styles = new HashMap<>();
    private final Map<StyleKind, String> defaults = new EnumMap<>(StyleKind.class);
    private final Set<String> otherDefaultKinds = new HashSet<>();
    private final Map<String, Effect> effects = new HashMap<>();
    private boolean defaultHidden;
    final WordNumberingVisibility numbering;

    WordEffectiveVisibility(WordBodyParts parts, BodyTraversal traversal) throws IOException, InvalidFormatException {
        this.traversal = traversal;
        numbering = new WordNumberingVisibility(traversal);
        Element definitions = parts.related("styles");
        if (definitions != null) {
            traversal.visit(0);
            traversal.children(new Item(definitions, 0), this::index);
        }
        Element numberingPart = parts.related("numbering");
        if (numberingPart != null) {
            traversal.visit(0);
            traversal.children(new Item(numberingPart, 0), numbering::index);
        }
    }

    static boolean enabled(String value) {
        return switch (value) {
            case "", "1", "true", "on" -> true;
            case "0", "false", "off" -> false;
            default -> throw undetermined();
        };
    }

    private void index(Item item) {
        switch (item.name()) {
            case "docDefaults" ->
                traversal.children(item, child -> {
                    if (child.name().equals("rPrDefault"))
                        traversal.children(child, properties -> {
                            if (properties.name().equals("rPr"))
                                defaultHidden = Boolean.TRUE.equals(vanish(properties));
                        });
                });
            case "style" -> {
                String kindSpelling = item.attribute("type");
                StyleKind kind = StyleKind.parse(kindSpelling);
                String id = item.attribute("styleId");
                if (id.isEmpty()) throw undetermined();
                class Definition {
                    String base = "";
                    boolean toggle;
                    int defined;
                    int conditional;
                    int rowBand;
                    int columnBand;
                    Selection selected = Selection.EMPTY;
                }
                var definition = new Definition();
                traversal.children(item, property -> {
                    switch (property.name()) {
                        case "tblPr" ->
                            traversal.children(property, child -> {
                                switch (child.name()) {
                                    case "tblStyleRowBandSize" ->
                                        definition.rowBand = WordTableVisibility.positive(child.attribute("val"));
                                    case "tblStyleColBandSize" ->
                                        definition.columnBand = WordTableVisibility.positive(child.attribute("val"));
                                    default -> {}
                                }
                            });
                        case "basedOn" -> definition.base = property.attribute("val");
                        case "rPr" -> definition.toggle = Boolean.TRUE.equals(vanish(property));
                        case "tblStylePr" ->
                            traversal.children(property, child -> {
                                if (child.name().equals("rPr")) {
                                    var value = vanish(child);
                                    if (value != null) {
                                        int bit = WordTableVisibility.Condition.bit(property.attribute("type"));
                                        if ((definition.defined & bit) != 0) throw undetermined();
                                        definition.defined |= bit;
                                        if (value) definition.conditional |= bit;
                                    }
                                }
                            });
                        case "pPr" ->
                            traversal.children(property, child -> {
                                if (child.name().equals("numPr")) definition.selected = numbering.selection(child);
                            });
                        default -> {}
                    }
                });
                Style parsed = new Style(
                        kind,
                        definition.base,
                        definition.toggle,
                        definition.defined,
                        definition.conditional,
                        new Bands(definition.rowBand, definition.columnBand),
                        definition.selected);
                if (styles.putIfAbsent(id, parsed) != null) throw undetermined();
                String defaultAttribute = item.attribute("default");
                if (!defaultAttribute.isEmpty() && enabled(defaultAttribute)) {
                    boolean duplicate = kind == StyleKind.OTHER
                            ? !otherDefaultKinds.add(kindSpelling)
                            : defaults.putIfAbsent(kind, id) != null;
                    if (duplicate) throw undetermined();
                }
            }
            default -> {}
        }
    }

    @Nullable
    Boolean vanish(Item properties) {
        Boolean[] value = {null};
        traversal.children(properties, property -> {
            if (property.name().equals("vanish")) {
                if (value[0] != null) throw undetermined();
                value[0] = enabled(property.attribute("val"));
            }
        });
        return value[0];
    }

    boolean hidden(
            WordTableVisibility.@Nullable Position table,
            String paragraph,
            String character,
            Selection selected,
            @Nullable Boolean direct) {
        if (direct != null) return direct;
        Effect tableEffect = table == null ? Effect.EMPTY : effect(StyleKind.TABLE, table.style());
        Effect paragraphEffect = effect(StyleKind.PARAGRAPH, paragraph);
        boolean conditional =
                table != null && table.toggle(tableEffect.defined(), tableEffect.conditional(), tableEffect.bands());
        return defaultHidden
                ^ conditional
                ^ tableEffect.toggle()
                ^ numbering.toggle(paragraphEffect.numbering().override(selected))
                ^ paragraphEffect.toggle()
                ^ effect(StyleKind.CHARACTER, character).toggle();
    }

    private Effect effect(StyleKind kind, String requested) {
        String id = requested.isEmpty() ? defaults.getOrDefault(kind, "") : requested;
        if (id.isEmpty()) return Effect.EMPTY;
        var pending = new ArrayDeque<String>();
        var seen = new HashSet<String>();
        Effect effect;
        while (true) {
            Style style = styles.get(id);
            if (style == null || style.kind() != kind) throw undetermined();
            effect = effects.get(id);
            if (effect != null) break;
            traversal.visit(pending.size());
            if (!seen.add(id)) throw undetermined();
            pending.push(id);
            id = style.base();
            if (id.isEmpty()) {
                effect = Effect.EMPTY;
                break;
            }
        }
        while (!pending.isEmpty()) {
            String derived = pending.pop();
            effect = effect.then(Objects.requireNonNull(styles.get(derived)));
            effects.put(derived, effect);
        }
        return effect;
    }
}
