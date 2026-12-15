package org.libprunus.json;

import java.util.List;

public final class JsonTreeGate {

    private JsonTreeGate() {}

    public static JsonTreeResult exact(JsonValue root, JsonLimits limits, List<JsonIJsonProof> proofs) {
        return TreeCheck.check(root, limits, proofs, JsonIJsonProof.Rule.EXACT_V1);
    }

    public static JsonTreeResult check(JsonValue root, JsonLimits limits, List<JsonIJsonProof> reusableProofs) {
        return TreeCheck.check(root, limits, reusableProofs);
    }
}
