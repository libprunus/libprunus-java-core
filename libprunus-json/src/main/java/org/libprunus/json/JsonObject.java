package org.libprunus.json;

import java.util.List;

public final class JsonObject extends JsonContainer implements JsonValue {

    private final List<JsonMember> members;

    public JsonObject(List<JsonMember> members) {
        this.members = List.copyOf(members);
    }

    public List<JsonMember> members() {
        return members;
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || other instanceof JsonObject that
                        && hashCode() == that.hashCode()
                        && sameContents(members, that.members);
    }

    @Override
    public int hashCode() {
        return cachedHash(members);
    }
}
