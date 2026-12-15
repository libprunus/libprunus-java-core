package org.libprunus.core.plugin.aot.log;

import java.util.List;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;
import org.libprunus.core.log.runtime.LogLevel;

final class SyntheticEnterEmitter {

    private SyntheticEnterEmitter() {
        throw new UnsupportedOperationException();
    }

    static void emit(
            ClassVisitor classVisitor,
            String classInternalName,
            AotMethodLoggingTransformer.SyntheticMethodRequest request,
            List<FieldExtractorRef> fieldExtractors) {
        MethodDescription method = request.method();
        AotMethodLoggingTransformer.MethodLogContext context = request.context();
        LogLevel enterLogLevel = context.enterLogLevel();

        String methodName = WeavingInternalNames.syntheticMethodName(
                WeavingInternalNames.SYNTHETIC_ENTER_PREFIX, method, request.overloadSuffix());
        String descriptor = SyntheticMethodEmitter.buildSyntheticEnterDescriptor(method);

        MethodVisitor methodVisitor = classVisitor.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, methodName, descriptor, null, null);
        methodVisitor.visitCode();

        int paramSlotCount = AsmEmitHelper.parameterSlotCount(method);
        int eventSlot = 1 + paramSlotCount;
        int contextSlot = eventSlot + 1;
        int exceptionSlot = contextSlot + 1;

        List<MethodEnterParameterPlanFactory.EnterParamPlan> enterParams =
                MethodEnterParameterPlanFactory.plan(method, request.methodPlan());

        SyntheticMethodSkeleton.emitWithErrorBoundary(
                methodVisitor,
                classInternalName,
                method,
                enterLogLevel,
                eventSlot,
                contextSlot,
                exceptionSlot,
                fieldExtractors,
                (m, eSlot, cSlot) -> emitEnterBody(m, cSlot, enterParams, context));

        methodVisitor.visitMaxs(0, 0);
        methodVisitor.visitEnd();
    }

    private static void emitEnterBody(
            MethodVisitor methodVisitor,
            int contextSlot,
            List<MethodEnterParameterPlanFactory.EnterParamPlan> params,
            AotMethodLoggingTransformer.MethodLogContext context) {
        String basePrefix = "|> [ENTER] " + context.renderedClassName() + "." + context.renderedMethodName() + "(";
        StringBuilder staticAccumulator = new StringBuilder(
                params.isEmpty() ? basePrefix : basePrefix + params.get(0).name() + "=");
        boolean acquired = false;
        for (int i = 0; i < params.size(); i++) {
            MethodEnterParameterPlanFactory.EnterParamPlan p = params.get(i);
            if (i > 0) {
                staticAccumulator.append(", ").append(p.name()).append("=");
            }
            if (p.masked()) {
                staticAccumulator.append(WeavingInternalNames.MASK_SENTINEL);
            } else {
                if (!acquired) {
                    AsmEmitHelper.emitAcquireWithPrefix(methodVisitor, contextSlot, staticAccumulator.toString());
                    acquired = true;
                } else {
                    AsmEmitHelper.appendString(methodVisitor, contextSlot, staticAccumulator.toString());
                }
                staticAccumulator.setLength(0);
                emitParameterValue(methodVisitor, contextSlot, p);
            }
        }
        staticAccumulator.append(")");
        if (!acquired) {
            AsmEmitHelper.emitAcquireWithPrefix(methodVisitor, contextSlot, staticAccumulator.toString());
        } else {
            AsmEmitHelper.appendString(methodVisitor, contextSlot, staticAccumulator.toString());
        }
    }

    private static void emitParameterValue(
            MethodVisitor methodVisitor, int contextSlot, MethodEnterParameterPlanFactory.EnterParamPlan p) {
        if (p.type().getSort() < Type.ARRAY) {
            SyntheticValueAppender.appendPrimitive(methodVisitor, contextSlot, p.type(), p.syntheticSlot());
        } else {
            SyntheticValueAppender.appendRender(methodVisitor, contextSlot, p.syntheticSlot());
        }
    }
}
