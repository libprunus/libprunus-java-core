package org.libprunus.json;

import java.util.Arrays;
import java.util.Comparator;

final class ObjectKeyOrder {

    private static final Comparator<JsonMember> BY_NAME = Comparator.comparing(JsonMember::name);

    private ObjectKeyOrder() {}

    static JsonMember[] sort(JsonObject object) {
        JsonMember[] members = object.members().toArray(new JsonMember[0]);
        Arrays.sort(members, BY_NAME);
        return members;
    }
}
