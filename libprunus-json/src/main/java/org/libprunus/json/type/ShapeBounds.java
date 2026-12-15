package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonTreeGate;
import org.libprunus.json.JsonTreeResult;
import org.libprunus.json.type.TypePlan.Kind;
import org.libprunus.json.type.TypePlan.Shape;

final class ShapeBounds {
    static final int FILE_NAME = 255;
    static final int FILE_REFERENCE = 512;
    private final TypePlan plan;
    private final long overflow;
    private final Set<Shape> active = new HashSet<>();
    private final Map<Shape, Long> memo = new HashMap<>();

    ShapeBounds(TypePlan plan) {
        this.plan = plan;
        overflow = plan.budget().json().maxWrittenCodePoints() + 1;
    }

    long maximum(Shape shape) {
        var known = memo.get(shape);
        if (known != null) return known;
        if (!active.add(shape)) return overflow;
        long value = switch (shape.kind) {
            case OBJECT -> object(shape);
            case VARIANT -> variant(shape);
            case REF -> maximum(plan.named(shape.text("ref", "")));
            case CHOICE -> choice(shape);
            case TEXT -> string(shape.number("max_length", 0));
            case FILE ->
                "{\"name\":,\"size\":,\"ref\":}".length()
                        + string(FILE_NAME)
                        + string(FILE_REFERENCE)
                        + shape.fileSizeBound().literal().length();
            case BOOLEAN -> 5;
            case DATE -> 12;
            case MOMENT -> 34;
            case DECIMAL -> 42;
            case INTEGER ->
                shape.attributes.get("min") instanceof JsonNumber lower
                                && shape.attributes.get("max") instanceof JsonNumber upper
                        ? Math.max(lower.literal().length(), upper.literal().length())
                        : overflow;
            case ANY -> overflow;
        };
        if (shape.many > 0 && shape.kind != Kind.CHOICE) value = 1 + (Math.min(overflow, value) + 1) * shape.many;
        active.remove(shape);
        value = Math.min(overflow, value);
        memo.put(shape, value);
        return value;
    }

    private long variant(Shape shape) {
        long maximum = 0;
        for (var entry : shape.variants.entrySet()) {
            long extra = shape.attributes.containsKey("tag")
                    ? quoted(shape.text("tag", ""))
                            + 1
                            + (entry.getValue().fields.isEmpty() ? 0 : 1)
                    : "{\"variant\":,\"fields\":}".length();
            maximum = Math.max(maximum, extra + quoted(entry.getKey()) + maximum(entry.getValue()));
        }
        return maximum;
    }

    private long object(Shape shape) {
        long length = 2;
        for (var field : shape.fields.values()) {
            length += (length == 2 ? 1 : 2) + quoted(field.name()) + maximum(field);
            if (length >= overflow) return overflow;
        }
        return length;
    }

    private long choice(Shape shape) {
        var lengths = new ArrayList<Long>();
        for (var option : shape.options.keySet()) lengths.add(quoted(option));
        if (shape.attributes.containsKey("own_answer"))
            lengths.add("{\"own_answer\":}".length() + string(shape.number("own_answer", 0)));
        lengths.sort(Comparator.reverseOrder());
        if (shape.many == 0) return lengths.getFirst();
        long length = 1;
        for (int i = 0; i < Math.min(lengths.size(), shape.many); i++) length += lengths.get(i) + 1;
        return length;
    }

    private static long string(int length) {
        return 2L + 6L * length;
    }

    private static long quoted(String value) {
        var proof = ((JsonTreeResult.Accepted) JsonTreeGate.exact(new JsonString(value), new JsonLimits(), List.of()))
                .proof();
        return proof.measures().written();
    }
}
