package org.libprunus.core.plugin.aot.log;

import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.jar.asm.Type;

final class MethodExitReturnPlanFactory {

    private MethodExitReturnPlanFactory() {
        throw new UnsupportedOperationException();
    }

    static ExitReturnPlan plan(MethodDescription method, ClassPlanAssembler.MethodPlan plan) {
        if (plan.returnSuppressed()) {
            return new ExitReturnPlan(Type.VOID_TYPE, false);
        }
        Type returnType = Type.getReturnType(method.getDescriptor());
        return new ExitReturnPlan(returnType, plan.returnMasked());
    }

    record ExitReturnPlan(Type returnType, boolean masked) {}
}
