package org.libprunus.json;

final class WrittenBudget {

    private long remaining;

    WrittenBudget(long limit) {
        remaining = limit;
    }

    long remaining() {
        return remaining;
    }

    boolean permits(long codePoints) {
        return codePoints <= remaining;
    }

    boolean take(long codePoints) {
        if (!permits(codePoints)) {
            return false;
        }
        remaining -= codePoints;
        return true;
    }
}
