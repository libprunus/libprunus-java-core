package org.libprunus.core.plugin.aot.log;

import java.util.ArrayList;
import java.util.List;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.jar.asm.Type;

final class MethodEnterParameterPlanFactory {

    private MethodEnterParameterPlanFactory() {
        throw new UnsupportedOperationException();
    }

    static List<EnterParamPlan> plan(MethodDescription method, ClassPlanAssembler.MethodPlan methodPlan) {
        List<EnterParamPlan> params = new ArrayList<>();
        AsmEmitHelper.forEachParameterSlot(method, 1, (parameter, type, slot) -> {
            int parameterIndex = parameter.getIndex();
            if (!methodPlan.isParameterSuppressed(parameterIndex)) {
                params.add(new EnterParamPlan(
                        AotMethodLoggingTransformer.replaceControlCharacters(parameter.getName()),
                        type,
                        slot,
                        methodPlan.isParamMasked(parameterIndex)));
            }
        });
        return params;
    }

    record EnterParamPlan(String name, Type type, int syntheticSlot, boolean masked) {}
}
