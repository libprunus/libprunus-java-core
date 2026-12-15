package org.libprunus.document.word.body;

import static org.libprunus.document.word.body.BodyTraversal.undetermined;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.body.BodyTraversal.Item;

final class WordNumberingVisibility {
    record Selection(@Nullable String number, @Nullable String level) {
        static final Selection EMPTY = new Selection(null, null);

        Selection override(Selection other) {
            return new Selection(
                    other.number == null ? number : other.number, other.level == null ? level : other.level);
        }
    }

    private record Level(String id, String level) {}

    private final BodyTraversal traversal;
    private final Map<String, String> definitions = new HashMap<>();
    private final Map<Level, Boolean> levels = new HashMap<>();
    private final Map<Level, Boolean> overrides = new HashMap<>();
    private final Set<String> linked = new HashSet<>();

    WordNumberingVisibility(BodyTraversal traversal) {
        this.traversal = traversal;
    }

    Selection selection(Item properties) {
        class Selected {
            @Nullable
            String number;

            @Nullable
            String level;
        }
        var selected = new Selected();
        traversal.children(properties, item -> {
            switch (item.name()) {
                case "numId" -> {
                    if (selected.number != null) throw undetermined();
                    selected.number = item.attribute("val");
                }
                case "ilvl" -> {
                    if (selected.level != null) throw undetermined();
                    selected.level = item.attribute("val");
                }
                default -> {}
            }
        });
        return new Selection(selected.number, selected.level);
    }

    void index(Item item) {
        switch (item.name()) {
            case "abstractNum" -> {
                String id = item.attribute("abstractNumId");
                traversal.children(item, child -> {
                    switch (child.name()) {
                        case "numStyleLink" -> linked.add(id);
                        case "lvl" -> put(levels, new Level(id, child.attribute("ilvl")), toggle(child));
                        default -> {}
                    }
                });
            }
            case "num" -> {
                String id = item.attribute("numId");
                traversal.children(item, child -> {
                    switch (child.name()) {
                        case "abstractNumId" -> put(definitions, id, child.attribute("val"));
                        case "lvlOverride" ->
                            traversal.children(child, override -> {
                                if (override.name().equals("lvl")) {
                                    put(overrides, new Level(id, child.attribute("ilvl")), toggle(override));
                                }
                            });
                        default -> {}
                    }
                });
            }
            default -> {}
        }
    }

    private static <K, V> void put(Map<K, V> target, K key, V value) {
        if (target.putIfAbsent(key, value) != null) throw undetermined();
    }

    private boolean toggle(Item level) {
        boolean[] hidden = {false};
        traversal.children(level, child -> {
            if (child.name().equals("rPr"))
                traversal.children(child, property -> {
                    if (property.name().equals("vanish"))
                        hidden[0] = WordEffectiveVisibility.enabled(property.attribute("val"));
                });
        });
        return hidden[0];
    }

    boolean toggle(Selection selection) {
        String number = selection.number();
        if (number == null || number.equals("0")) return false;
        String level = selection.level() == null ? "0" : selection.level();
        Boolean override = overrides.get(new Level(number, level));
        if (override != null) return override;
        String definition = definitions.get(number);
        if (definition == null || linked.contains(definition)) throw undetermined();
        Boolean applicable = levels.get(new Level(definition, level));
        if (applicable == null) throw undetermined();
        return applicable;
    }
}
