package org.libprunus.core.plugin.aot.log;

import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.jar.asm.Type;

final class LightweightInjectionPlanFactory {

    private LightweightInjectionPlanFactory() {
        throw new UnsupportedOperationException();
    }

    static LightweightInjectionPlan plan(MethodDescription method, String overloadSuffix, boolean returnSuppressed) {
        Type returnType = Type.getReturnType(method.getDescriptor());
        Type exitType = returnSuppressed ? Type.VOID_TYPE : returnType;
        return new LightweightInjectionPlan(
                WeavingInternalNames.syntheticMethodName(
                        WeavingInternalNames.SYNTHETIC_ENTER_PREFIX, method, overloadSuffix),
                SyntheticMethodEmitter.buildSyntheticEnterDescriptor(method),
                WeavingInternalNames.syntheticMethodName(
                        WeavingInternalNames.SYNTHETIC_EXIT_PREFIX, method, overloadSuffix),
                SyntheticMethodEmitter.buildSyntheticExitDescriptor(exitType));
    }

    record LightweightInjectionPlan(
            String syntheticEnterName,
            String syntheticEnterDescriptor,
            String syntheticExitName,
            String syntheticExitDescriptor) {}
}
