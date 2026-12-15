package org.libprunus.json;

import java.util.List;

public record JsonTreePosition(List<Integer> slots) {

    public JsonTreePosition {
        slots = List.copyOf(slots);
    }
}
