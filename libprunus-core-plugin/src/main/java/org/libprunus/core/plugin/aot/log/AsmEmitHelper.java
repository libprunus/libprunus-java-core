package org.libprunus.core.plugin.aot.log;

import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.ParameterDescription;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;

final class AsmEmitHelper {

    private AsmEmitHelper() {
        throw new UnsupportedOperationException();
    }

    static void appendString(MethodVisitor methodVisitor, int contextSlot, String value) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitLdcInsn(value);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "append",
                AsmDescriptors.CONTEXT_APPEND_TEXT_DESCRIPTOR,
                false);
        methodVisitor.visitInsn(Opcodes.POP);
    }

    static void markRenderTruncation(MethodVisitor methodVisitor, int contextSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "markRenderTruncation",
                AsmDescriptors.CONTEXT_MARK_RENDER_TRUNCATION_DESCRIPTOR,
                false);
    }

    static void emitIsTruncated(MethodVisitor methodVisitor, int contextSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "isTruncated",
                AsmDescriptors.CONTEXT_IS_TRUNCATED_DESCRIPTOR,
                false);
    }

    static void emitAcquireWithPrefix(MethodVisitor methodVisitor, int contextSlot, String prefix) {
        methodVisitor.visitLdcInsn(prefix);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                WeavingInternalNames.STRING_BUILDER_POOL_INTERNAL_NAME,
                "acquireWithPrefix",
                AsmDescriptors.ACQUIRE_WITH_PREFIX_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, contextSlot);
    }

    static int firstParameterSlot(MethodDescription method) {
        return method.isStatic() ? 0 : 1;
    }

    static int parameterSlotCount(MethodDescription method) {
        return method.getStackSize() - firstParameterSlot(method);
    }

    static void forEachParameterSlot(MethodDescription method, int firstSlot, ParameterSlotConsumer consumer) {
        int slot = firstSlot;
        for (ParameterDescription parameter : method.getParameters()) {
            Type type = Type.getType(parameter.getType().asErasure().getDescriptor());
            consumer.accept(parameter, type, slot);
            slot += type.getSize();
        }
    }

    interface ParameterSlotConsumer {
        void accept(ParameterDescription parameter, Type type, int slot);
    }
}
