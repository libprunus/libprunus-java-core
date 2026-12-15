package org.libprunus.json;

import org.jspecify.annotations.Nullable;

final class JsonUnicode {

    enum Fault {
        UNPAIRED_SURROGATE,
        NONCHARACTER;

        JsonFailure kind() {
            return switch (this) {
                case UNPAIRED_SURROGATE -> JsonFailure.UNPAIRED_SURROGATE;
                case NONCHARACTER -> JsonFailure.NONCHARACTER;
            };
        }
    }

    private JsonUnicode() {}

    static @Nullable Fault fault(int codePoint) {
        if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
            return Fault.UNPAIRED_SURROGATE;
        }
        if ((codePoint >= 0xFDD0 && codePoint <= 0xFDEF) || (codePoint & 0xFFFF) >= 0xFFFE) {
            return Fault.NONCHARACTER;
        }
        return null;
    }
}
