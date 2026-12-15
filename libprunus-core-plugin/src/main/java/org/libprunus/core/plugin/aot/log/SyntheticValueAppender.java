package org.libprunus.core.plugin.aot.log;

import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;

final class SyntheticValueAppender {

    private SyntheticValueAppender() {
        throw new UnsupportedOperationException();
    }

    static void appendPrimitive(MethodVisitor methodVisitor, int contextSlot, Type type, int valueSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitVarInsn(type.getOpcode(Opcodes.ILOAD), valueSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "append",
                AsmDescriptors.contextAppendPrimitiveDescriptor(type),
                false);
        methodVisitor.visitInsn(Opcodes.POP);
    }

    static void appendRender(MethodVisitor methodVisitor, int contextSlot, int valueSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, valueSlot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "render",
                AsmDescriptors.CONTEXT_APPEND_OBJECT_DESCRIPTOR,
                false);
    }
}
