package org.libprunus.core.plugin.aot.log;

import java.util.List;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;
import org.libprunus.core.log.runtime.LogLevel;

final class SyntheticExitEmitter {

    private SyntheticExitEmitter() {
        throw new UnsupportedOperationException();
    }

    static void emit(
            ClassVisitor classVisitor,
            String classInternalName,
            AotMethodLoggingTransformer.SyntheticMethodRequest request,
            List<FieldExtractorRef> fieldExtractors) {
        MethodDescription method = request.method();
        AotMethodLoggingTransformer.MethodLogContext context = request.context();
        LogLevel exitLogLevel = context.exitLogLevel();

        String methodName = WeavingInternalNames.syntheticMethodName(
                WeavingInternalNames.SYNTHETIC_EXIT_PREFIX, method, request.overloadSuffix());
        MethodExitReturnPlanFactory.ExitReturnPlan exitReturn =
                MethodExitReturnPlanFactory.plan(method, request.methodPlan());
        String descriptor = SyntheticMethodEmitter.buildSyntheticExitDescriptor(exitReturn.returnType());

        MethodVisitor methodVisitor = classVisitor.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, methodName, descriptor, null, null);
        methodVisitor.visitCode();

        int returnSlotCount = exitReturn.returnType() == Type.VOID_TYPE
                ? 0
                : exitReturn.returnType().getSize();
        int eventSlot = 1 + returnSlotCount;
        int contextSlot = eventSlot + 1;
        int exceptionSlot = contextSlot + 1;

        SyntheticMethodSkeleton.emitWithErrorBoundary(
                methodVisitor,
                classInternalName,
                method,
                exitLogLevel,
                eventSlot,
                contextSlot,
                exceptionSlot,
                fieldExtractors,
                (m, eSlot, cSlot) -> emitExitBody(m, cSlot, exitReturn.returnType(), exitReturn.masked(), context));

        methodVisitor.visitMaxs(0, 0);
        methodVisitor.visitEnd();
    }

    private static void emitExitBody(
            MethodVisitor methodVisitor,
            int contextSlot,
            Type returnType,
            boolean returnMasked,
            AotMethodLoggingTransformer.MethodLogContext context) {
        String exitPrefix = "|< [EXIT] " + context.renderedClassName() + "." + context.renderedMethodName() + "(";
        if (returnType == Type.VOID_TYPE) {
            AsmEmitHelper.emitAcquireWithPrefix(methodVisitor, contextSlot, exitPrefix + ")");
        } else if (returnMasked) {
            AsmEmitHelper.emitAcquireWithPrefix(
                    methodVisitor, contextSlot, exitPrefix + "value=" + WeavingInternalNames.MASK_SENTINEL + ")");
        } else {
            AsmEmitHelper.emitAcquireWithPrefix(methodVisitor, contextSlot, exitPrefix + "value=");
            int returnValueSlot = 1;
            emitReturnValue(methodVisitor, contextSlot, returnType, returnValueSlot);
            AsmEmitHelper.appendString(methodVisitor, contextSlot, ")");
        }
    }

    private static void emitReturnValue(
            MethodVisitor methodVisitor, int contextSlot, Type returnType, int returnValueSlot) {
        if (returnType.getSort() < Type.ARRAY) {
            SyntheticValueAppender.appendPrimitive(methodVisitor, contextSlot, returnType, returnValueSlot);
        } else {
            SyntheticValueAppender.appendRender(methodVisitor, contextSlot, returnValueSlot);
        }
    }
}
