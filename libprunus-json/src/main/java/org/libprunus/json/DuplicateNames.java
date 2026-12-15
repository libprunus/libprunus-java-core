package org.libprunus.json;

import java.util.ArrayList;
import java.util.HashSet;

final class DuplicateNames {

    private final ArrayList<Storage> reusable = new ArrayList<>();
    private int activeDepth;

    DuplicateNames() {}

    void containerBoundary(JsonToken token, boolean checkNames) {
        if (checkNames) {
            switch (token) {
                case START_OBJECT -> pushObject();
                case END_OBJECT -> popObject();
                case START_ARRAY, END_ARRAY -> {}
                default -> throw new IllegalStateException("token is not a container boundary");
            }
        }
    }

    void pushObject() {
        if (activeDepth == reusable.size()) {
            reusable.add(new Storage());
        }
        activeDepth++;
    }

    boolean add(String name) {
        return reusable.get(activeDepth - 1).names.add(name);
    }

    void popObject() {
        if (activeDepth == 0) {
            throw new IllegalStateException("no object scope is open");
        }
        reusable.get(--activeDepth).clear();
    }

    void clear() {
        while (activeDepth != 0) {
            popObject();
        }
    }

    private static final class Storage {

        private static final int RETAINED_SIZE_RATIO = 4;

        private HashSet<String> names = new HashSet<>();
        private int peakSize;

        private void clear() {
            int size = names.size();
            if (size == 0) {
                return;
            }
            if ((long) size * RETAINED_SIZE_RATIO < peakSize) {
                names = new HashSet<>();
                peakSize = 0;
            } else {
                peakSize = Math.max(peakSize, size);
                names.clear();
            }
        }
    }
}
