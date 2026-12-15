package org.libprunus.document.word;

import org.jspecify.annotations.Nullable;
import org.w3c.dom.Node;

// Handles ride on the working tree so that a traversal after an edit finds which nodes survived it.
final class WordIdentityData {
    private static final String HANDLE = "libprunus.handle";
    private static final String CREATED = "libprunus.created";

    private WordIdentityData() {}

    @Nullable
    static String handle(Node node) {
        return node.getUserData(HANDLE) instanceof String handle ? handle : null;
    }

    static void handle(Node node, String handle) {
        node.setUserData(HANDLE, handle, null);
    }

    static void created(Node node, int sequence) {
        node.setUserData(CREATED, sequence, null);
    }

    static int created(Node node) {
        return node.getUserData(CREATED) instanceof Integer sequence ? sequence : Integer.MAX_VALUE;
    }

    static void copy(Node from, Node to) {
        if (from.getUserData(HANDLE) instanceof String handle) to.setUserData(HANDLE, handle, null);
    }
}
