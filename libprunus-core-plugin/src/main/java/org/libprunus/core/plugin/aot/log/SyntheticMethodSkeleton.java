package org.libprunus.core.plugin.aot.log;

import java.util.List;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.jar.asm.Label;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import org.libprunus.core.log.runtime.LogLevel;

final class SyntheticMethodSkeleton {

    private SyntheticMethodSkeleton() {
        throw new UnsupportedOperationException();
    }

    static String qualifiedMethodSignature(String classInternalName, MethodDescription method) {
        return classInternalName.replace('/', '.') + "#" + method.getInternalName() + method.getDescriptor();
    }

    static void emitAtLevel(MethodVisitor methodVisitor, LogLevel level) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 0);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEINTERFACE,
                AsmDescriptors.LOGGER_INTERNAL_NAME,
                level.fluentMethodName(),
                AsmDescriptors.LOGGER_FLUENT_DESCRIPTOR,
                true);
    }

    static void emitEnrichInvocation(MethodVisitor methodVisitor, String classInternalName, int eventSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, eventSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                classInternalName,
                WeavingInternalNames.SYNTHETIC_ENRICH_METHOD,
                AsmDescriptors.ENRICH_METHOD_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, eventSlot);
    }

    static void emitMarkRenderTruncationIfTruncated(MethodVisitor methodVisitor, int contextSlot) {
        Label skipMark = new Label();
        AsmEmitHelper.emitIsTruncated(methodVisitor, contextSlot);
        methodVisitor.visitJumpInsn(Opcodes.IFEQ, skipMark);
        AsmEmitHelper.markRenderTruncation(methodVisitor, contextSlot);
        methodVisitor.visitLabel(skipMark);
    }

    static void logAndReleaseContext(MethodVisitor methodVisitor, int contextSlot, int eventSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, eventSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "logAndRelease",
                AsmDescriptors.CONTEXT_LOG_AND_RELEASE_DESCRIPTOR,
                false);
    }

    interface BodyEmitter {
        void emit(MethodVisitor methodVisitor, int eventSlot, int contextSlot);
    }

    static void emitWithErrorBoundary(
            MethodVisitor methodVisitor,
            String classInternalName,
            MethodDescription method,
            LogLevel level,
            int eventSlot,
            int contextSlot,
            int exceptionSlot,
            List<FieldExtractorRef> fieldExtractors,
            BodyEmitter body) {
        methodVisitor.visitInsn(Opcodes.ACONST_NULL);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, eventSlot);
        methodVisitor.visitInsn(Opcodes.ACONST_NULL);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, contextSlot);

        Label tryStart = new Label();
        Label tryEnd = new Label();
        Label handler = new Label();
        methodVisitor.visitTryCatchBlock(tryStart, tryEnd, handler, "java/lang/Throwable");

        methodVisitor.visitLabel(tryStart);
        emitAtLevel(methodVisitor, level);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, eventSlot);
        if (!fieldExtractors.isEmpty()) {
            emitEnrichInvocation(methodVisitor, classInternalName, eventSlot);
        }
        body.emit(methodVisitor, eventSlot, contextSlot);
        emitMarkRenderTruncationIfTruncated(methodVisitor, contextSlot);

        logAndReleaseContext(methodVisitor, contextSlot, eventSlot);
        methodVisitor.visitLabel(tryEnd);
        methodVisitor.visitInsn(Opcodes.RETURN);

        methodVisitor.visitLabel(handler);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, exceptionSlot);
        methodVisitor.visitLdcInsn(qualifiedMethodSignature(classInternalName, method));
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, exceptionSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "handleRenderFailure",
                AsmDescriptors.RUNTIME_HANDLE_RENDER_FAILURE_DESCRIPTOR,
                false);
        methodVisitor.visitInsn(Opcodes.RETURN);
    }
}
