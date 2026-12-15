package org.libprunus.core.plugin.aot.log;

import java.util.ArrayList;
import java.util.List;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.ParameterDescription;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;

final class SyntheticMethodEmitter {

    private SyntheticMethodEmitter() {
        throw new UnsupportedOperationException();
    }

    static void emitEnrichMethod(ClassVisitor classVisitor, List<FieldExtractorRef> fieldExtractors) {
        MethodVisitor methodVisitor = classVisitor.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                WeavingInternalNames.SYNTHETIC_ENRICH_METHOD,
                AsmDescriptors.ENRICH_METHOD_DESCRIPTOR,
                null,
                null);
        methodVisitor.visitCode();
        methodVisitor.visitVarInsn(Opcodes.ALOAD, 0);
        for (FieldExtractorRef extractor : fieldExtractors) {
            Type returnType = Type.getReturnType(extractor.methodDescriptor());
            Type[] argTypes = Type.getArgumentTypes(extractor.methodDescriptor());
            if (returnType == Type.VOID_TYPE || argTypes.length > 0) {
                throw new IllegalStateException("Field extractor must be a no-arg method and cannot return void: "
                        + extractor.ownerInternalName() + "#" + extractor.methodName());
            }
            methodVisitor.visitLdcInsn(extractor.fieldName());
            methodVisitor.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    extractor.ownerInternalName(),
                    extractor.methodName(),
                    extractor.methodDescriptor(),
                    extractor.isInterface());
            emitAutoboxing(methodVisitor, returnType);
            methodVisitor.visitMethodInsn(
                    Opcodes.INVOKEINTERFACE,
                    AsmDescriptors.LOGGING_EVENT_BUILDER_INTERNAL_NAME,
                    "addKeyValue",
                    AsmDescriptors.ADD_KEY_VALUE_DESCRIPTOR,
                    true);
        }
        methodVisitor.visitInsn(Opcodes.ARETURN);
        methodVisitor.visitMaxs(0, 0);
        methodVisitor.visitEnd();
    }

    static String buildSyntheticEnterDescriptor(MethodDescription method) {
        List<Type> types = new ArrayList<>();
        types.add(Type.getObjectType(AsmDescriptors.LOGGER_INTERNAL_NAME));
        for (ParameterDescription param : method.getParameters()) {
            types.add(Type.getType(param.getType().asErasure().getDescriptor()));
        }
        return Type.getMethodDescriptor(Type.VOID_TYPE, types.toArray(Type[]::new));
    }

    static String buildSyntheticExitDescriptor(Type returnType) {
        Type loggerType = Type.getObjectType(AsmDescriptors.LOGGER_INTERNAL_NAME);
        if (returnType == Type.VOID_TYPE) {
            return Type.getMethodDescriptor(Type.VOID_TYPE, loggerType);
        }
        return Type.getMethodDescriptor(Type.VOID_TYPE, loggerType, returnType);
    }

    private static void emitAutoboxing(MethodVisitor methodVisitor, Type returnType) {
        switch (returnType.getSort()) {
            case Type.BOOLEAN -> emitValueOf(methodVisitor, "java/lang/Boolean", "Z");
            case Type.BYTE -> emitValueOf(methodVisitor, "java/lang/Byte", "B");
            case Type.CHAR -> emitValueOf(methodVisitor, "java/lang/Character", "C");
            case Type.SHORT -> emitValueOf(methodVisitor, "java/lang/Short", "S");
            case Type.INT -> emitValueOf(methodVisitor, "java/lang/Integer", "I");
            case Type.LONG -> emitValueOf(methodVisitor, "java/lang/Long", "J");
            case Type.FLOAT -> emitValueOf(methodVisitor, "java/lang/Float", "F");
            case Type.DOUBLE -> emitValueOf(methodVisitor, "java/lang/Double", "D");
            default -> {
                /* reference types need no boxing */
            }
        }
    }

    private static void emitValueOf(MethodVisitor methodVisitor, String wrapperInternalName, String primDescriptor) {
        methodVisitor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                wrapperInternalName,
                "valueOf",
                "(" + primDescriptor + ")L" + wrapperInternalName + ";",
                false);
    }
}
