package org.libprunus.ai.construction.fixture

import groovy.transform.CompileStatic
import java.time.Duration
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.core.bytes.Bytes

@CompileStatic
final class NamedConstructionTestData {

    static SlotRegistration.ExclusiveLimit configuredExclusiveLimit(ConstructionBounds bounds, Map<String, ?> fields) {
        SlotRegistration.ExclusiveLimit.builder(bounds)
                .hardTaskBound((Duration) fields.get('hardTaskBound'))
                .maximumPredictedTokens((int) fields.get('maximumPredictedTokens'))
                .serverTaskLimit((Duration) fields.get('serverTaskLimit'))
                .evidence((Bytes) fields.get('evidence'))
                .build()
    }

}
