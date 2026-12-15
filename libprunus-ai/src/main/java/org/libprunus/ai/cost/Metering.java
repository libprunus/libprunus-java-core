package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.usage.MeteringGroup;
import org.libprunus.ai.usage.NormalizedUsage;

public sealed interface Metering permits Metering.Call, Metering.Group {
    record Call(NormalizedUsage usage) implements Metering {
        public Call {
            BuilderLifecycle.require(usage, "call usage", COST);
        }
    }

    /** The context selection must be proved for the group. */
    record Group(MeteringGroup usage, ContextSelection context) implements Metering {
        public Group {
            BuilderLifecycle.require(usage, "group usage", COST);
            BuilderLifecycle.require(context, "group context", COST);
        }
    }
}
