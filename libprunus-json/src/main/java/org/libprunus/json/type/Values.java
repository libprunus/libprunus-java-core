package org.libprunus.json.type;

import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan.ReadOptions;
import org.libprunus.json.type.TypePlan.Rejected;
import org.libprunus.json.type.TypePlan.ValueReading;

public final class Values {
    private Values() {}

    public static ValueReading read(TypePlan plan, Bytes input, ReadOptions options) {
        var reading = plan.input(input, options);
        if (reading instanceof Rejected rejected) return rejected;
        return plan.validate(reading, options);
    }

    public static ValueReading read(TypePlan plan, JsonValue input, ReadOptions options) {
        var reading = plan.input(input, options);
        if (reading instanceof Rejected rejected) return rejected;
        return plan.validate(reading, options);
    }
}
