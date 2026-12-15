package org.libprunus.core.plugin.aot.log;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.description.field.FieldDescription.InDefinedShape;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.Label;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;
import net.bytebuddy.pool.TypePool;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.plugin.aot.classfile.JvmDescriptor;

final class AotPojoTransformer extends AsmVisitorWrapper.AbstractBase {

    private final TypeDescription instrumentedType;
    private final RegistryRouteGraph routeGraph;

    AotPojoTransformer(TypeDescription instrumentedType, RegistryRouteGraph routeGraph) {
        this.instrumentedType = instrumentedType;
        this.routeGraph = routeGraph;
    }

    @Override
    public int mergeWriter(int flags) {
        return flags | ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS;
    }

    @Override
    public ClassVisitor wrap(
            TypeDescription typeDescription,
            ClassVisitor classVisitor,
            Implementation.Context implementationContext,
            TypePool typePool,
            FieldList<InDefinedShape> fields,
            MethodList<?> methods,
            int writerFlags,
            int readerFlags) {
        List<FieldRenderSlot> slots = routeGraph.toStringFieldChain(typeDescription);
        return new ClassVisitor(Opcodes.ASM9, classVisitor) {
            @Override
            public @Nullable MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (("toString".equals(name) && "()Ljava/lang/String;".equals(descriptor))
                        || (WeavingInternalNames.AOT_RENDER_METHOD.equals(name)
                                && WeavingInternalNames.AOT_RENDER_DESCRIPTOR.equals(descriptor))) {
                    return null;
                }
                return super.visitMethod(access, name, descriptor, signature, exceptions);
            }

            @Override
            public void visitEnd() {
                writeToStringTrampoline(cv, typeDescription);
                writeRenderMethod(cv, typeDescription, slots);
                super.visitEnd();
            }
        };
    }

    private void writeToStringTrampoline(ClassVisitor visitor, TypeDescription typeDescription) {
        String ownerQualifiedClassName = typeDescription.getName() + "#toString";
        MethodVisitor methodVisitor = visitor.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNTHETIC, "toString", "()Ljava/lang/String;", null, null);
        methodVisitor.visitCode();

        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                WeavingInternalNames.STRING_BUILDER_POOL_INTERNAL_NAME,
                "acquire",
                AsmDescriptors.STRING_BUILDER_ACQUIRE_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, 1);

        Label tryStart = new Label();
        Label tryEnd = new Label();
        Label catchHandler = new Label();

        methodVisitor.visitTryCatchBlock(tryStart, tryEnd, catchHandler, "java/lang/Throwable");

        methodVisitor.visitLabel(tryStart);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 1);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                WeavingInternalNames.AOT_RUNTIME_INTERNAL_NAME,
                "getGlobalMaxMessageLength",
                "()I",
                false);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "setMaxMessageLength",
                AsmDescriptors.CONTEXT_SET_MAX_MESSAGE_LENGTH_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 0);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 1);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                instrumentedType.getInternalName(),
                WeavingInternalNames.AOT_RENDER_METHOD,
                WeavingInternalNames.AOT_RENDER_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 1);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "toString",
                AsmDescriptors.STRING_BUILDER_TO_STRING_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, 2);
        methodVisitor.visitLabel(tryEnd);

        methodVisitor.visitVarInsn(Opcodes.ALOAD, 1);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                WeavingInternalNames.STRING_BUILDER_POOL_INTERNAL_NAME,
                "release",
                AsmDescriptors.STRING_BUILDER_RELEASE_DESCRIPTOR,
                false);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 2);
        methodVisitor.visitInsn(Opcodes.ARETURN);

        methodVisitor.visitLabel(catchHandler);
        methodVisitor.visitVarInsn(Opcodes.ASTORE, 3);
        methodVisitor.visitLdcInsn(ownerQualifiedClassName);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 1);
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 3);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "recoverToStringFallback",
                AsmDescriptors.RUNTIME_TO_STRING_FALLBACK_DESCRIPTOR,
                false);
        methodVisitor.visitInsn(Opcodes.ARETURN);

        methodVisitor.visitMaxs(0, 0);
        methodVisitor.visitEnd();
    }

    private void writeRenderMethod(ClassVisitor visitor, TypeDescription typeDescription, List<FieldRenderSlot> slots) {
        MethodVisitor methodVisitor = visitor.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNTHETIC,
                WeavingInternalNames.AOT_RENDER_METHOD,
                WeavingInternalNames.AOT_RENDER_DESCRIPTOR,
                null,
                null);
        methodVisitor.visitCode();
        writeRenderMethodBody(methodVisitor, typeDescription, slots);
        methodVisitor.visitMaxs(0, 0);
        methodVisitor.visitEnd();
    }

    private void writeRenderMethodBody(
            MethodVisitor methodVisitor, TypeDescription typeDescription, List<FieldRenderSlot> slots) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 1);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "isTruncated",
                AsmDescriptors.CONTEXT_IS_TRUNCATED_DESCRIPTOR,
                false);
        Label continueLabel = new Label();
        methodVisitor.visitJumpInsn(Opcodes.IFEQ, continueLabel);
        methodVisitor.visitInsn(Opcodes.RETURN);
        methodVisitor.visitLabel(continueLabel);

        Set<String> shadowedFieldNames = shadowedFieldNames(slots);
        String renderedClassName = routeGraph.classNameOf(typeDescription);
        StringBuilder fixedAccumulator = new StringBuilder(renderedClassName).append("(");

        Label truncationLabel = new Label();

        for (int index = 0; index < slots.size(); index++) {
            FieldRenderSlot slot = slots.get(index);
            if (index > 0) {
                fixedAccumulator.append(", ");
            }
            switch (slot.family()) {
                case MASK -> emitMaskedField(slot, shadowedFieldNames, fixedAccumulator);
                case PASS_THROUGH -> {
                    emitUnmaskedField(methodVisitor, slot, shadowedFieldNames, fixedAccumulator, 1);
                    emitBudgetGuard(methodVisitor, 1, truncationLabel);
                }
                case SUPPRESS, NONE ->
                    throw new IllegalStateException("SUPPRESS/NONE field leaked into render chain: "
                            + slot.declaringClassInternalName() + "#" + slot.name());
            }
        }
        fixedAccumulator.append(")");
        AsmEmitHelper.appendString(methodVisitor, 1, fixedAccumulator.toString());
        emitBudgetGuard(methodVisitor, 1, truncationLabel);

        methodVisitor.visitInsn(Opcodes.RETURN);

        methodVisitor.visitLabel(truncationLabel);
        AsmEmitHelper.markRenderTruncation(methodVisitor, 1);
        methodVisitor.visitInsn(Opcodes.RETURN);
    }

    private static void emitMaskedField(
            FieldRenderSlot slot, Set<String> shadowedFieldNames, StringBuilder fixedAccumulator) {
        fixedAccumulator
                .append(fieldLabel(slot, shadowedFieldNames))
                .append("=")
                .append(WeavingInternalNames.MASK_SENTINEL);
    }

    private static void emitUnmaskedField(
            MethodVisitor methodVisitor,
            FieldRenderSlot slot,
            Set<String> shadowedFieldNames,
            StringBuilder fixedAccumulator,
            int contextSlot) {
        fixedAccumulator.append(fieldLabel(slot, shadowedFieldNames)).append("=");
        AsmEmitHelper.appendString(methodVisitor, contextSlot, fixedAccumulator.toString());
        emitRenderedFieldValue(methodVisitor, slot, contextSlot);
        fixedAccumulator.setLength(0);
    }

    private static void emitBudgetGuard(MethodVisitor methodVisitor, int contextSlot, Label truncationLabel) {
        AsmEmitHelper.emitIsTruncated(methodVisitor, contextSlot);
        methodVisitor.visitJumpInsn(Opcodes.IFNE, truncationLabel);
    }

    private static void emitRenderedFieldValue(MethodVisitor methodVisitor, FieldRenderSlot slot, int contextSlot) {
        String descriptor = slot.descriptor();
        if (isArrayDescriptor(descriptor) || isObjectDescriptor(descriptor)) {
            emitRefAppend(methodVisitor, slot, contextSlot);
            return;
        }
        emitPrimitiveAppend(methodVisitor, slot, contextSlot);
    }

    private static void emitRefAppend(MethodVisitor methodVisitor, FieldRenderSlot slot, int contextSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        emitFieldValue(methodVisitor, slot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "render",
                AsmDescriptors.CONTEXT_APPEND_OBJECT_DESCRIPTOR,
                false);
    }

    private static void emitPrimitiveAppend(MethodVisitor methodVisitor, FieldRenderSlot slot, int contextSlot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, contextSlot);
        emitFieldValue(methodVisitor, slot);
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                AsmDescriptors.STRING_BUILDER_WITH_CONTEXT_INTERNAL_NAME,
                "append",
                AsmDescriptors.contextAppendPrimitiveDescriptor(descriptorType(slot.descriptor())),
                false);
        methodVisitor.visitInsn(Opcodes.POP);
    }

    private static void emitFieldValue(MethodVisitor methodVisitor, FieldRenderSlot slot) {
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 0);
        methodVisitor.visitFieldInsn(
                Opcodes.GETFIELD, slot.declaringClassInternalName(), slot.name(), slot.descriptor());
    }

    private static Type descriptorType(String descriptor) {
        return switch (descriptor) {
            case JvmDescriptor.BOOLEAN -> Type.BOOLEAN_TYPE;
            case JvmDescriptor.CHAR -> Type.CHAR_TYPE;
            case JvmDescriptor.LONG -> Type.LONG_TYPE;
            case JvmDescriptor.FLOAT -> Type.FLOAT_TYPE;
            case JvmDescriptor.DOUBLE -> Type.DOUBLE_TYPE;
            default -> Type.INT_TYPE;
        };
    }

    private static boolean isArrayDescriptor(String descriptor) {
        return descriptor.startsWith("[");
    }

    private static boolean isObjectDescriptor(String descriptor) {
        return descriptor.length() >= 2 && descriptor.charAt(0) == 'L';
    }

    private static Set<String> shadowedFieldNames(List<FieldRenderSlot> slots) {
        Set<String> duplicates = new HashSet<>();
        Set<String> seen = new HashSet<>();
        for (FieldRenderSlot slot : slots) {
            if (!seen.add(slot.name())) {
                duplicates.add(slot.name());
            }
        }
        return duplicates;
    }

    private static String fieldLabel(FieldRenderSlot slot, Set<String> shadowedFieldNames) {
        if (!shadowedFieldNames.contains(slot.name())) {
            return slot.name();
        }
        return slot.name() + "(" + slot.declaringClassSimpleName() + ")";
    }
}
