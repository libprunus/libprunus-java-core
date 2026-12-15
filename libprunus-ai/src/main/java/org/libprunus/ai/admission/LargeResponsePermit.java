package org.libprunus.ai.admission;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

public interface LargeResponsePermit extends AutoCloseable {

    @NotApi
    static void release(@Nullable LargeResponsePermit permit) {
        if (permit != null) {
            try {
                permit.close();
            } catch (RuntimeException failure) {
                RuleRefusal.record(RefusalRule.RELEASE_DELIVERY_FAILED, "large response permit");
            }
        }
    }

    /** Releases the permit. Subsequent calls have no effect. */
    @Override
    void close();
}
