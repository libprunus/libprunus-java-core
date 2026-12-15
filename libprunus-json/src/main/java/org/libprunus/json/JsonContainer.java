package org.libprunus.json;

import java.util.List;

abstract sealed class JsonContainer permits JsonArray, JsonObject {

    private int hash;
    private boolean hashIsZero;

    final int cachedHash(List<?> contents) {
        int cached = hash;
        if (cached == 0 && !hashIsZero) {
            cached = contents.hashCode();
            if (cached == 0) {
                hashIsZero = true;
            } else {
                hash = cached;
            }
        }
        return cached;
    }

    final boolean sameContents(List<?> own, List<?> other) {
        int size = own.size();
        if (size != other.size()) {
            return false;
        }
        for (int index = 0; index < size; index++) {
            if (!own.get(index).equals(other.get(index))) {
                return false;
            }
        }
        return true;
    }
}
