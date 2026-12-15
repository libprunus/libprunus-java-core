package org.libprunus.core.plugin.weaving;

import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.StringJoiner;
import java.util.stream.Stream;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Around;

final class WrapperChain {
    private static final ClassDesc SUPPLIER = ClassDesc.of("java.util.function.Supplier");
    private static final ClassDesc RUNNABLE = ClassDesc.of("java.lang.Runnable");
    private static final DirectMethodHandleDesc METAFACTORY = ConstantDescs.ofCallsiteBootstrap(
            ClassDesc.of("java.lang.invoke.LambdaMetafactory"),
            "metafactory",
            ConstantDescs.CD_CallSite,
            ConstantDescs.CD_MethodType,
            ConstantDescs.CD_MethodHandle,
            ConstantDescs.CD_MethodType);

    private final MethodModel method;
    private final List<Around> wrappers;
    private final MethodTypeDesc descriptor;
    private final ClassDesc owner;
    private final boolean isStatic;
    private final String prefix;

    WrapperChain(MethodModel method, List<Around> wrappers) {
        this.method = method;
        this.wrappers = wrappers;
        descriptor = method.methodTypeSymbol();
        var model = method.parent().orElseThrow();
        owner = model.thisClass().asSymbol();
        isStatic = (method.flags().flagsMask() & ClassFile.ACC_STATIC) != 0;
        String name = "$prunus$" + method.methodName().stringValue() + "$";
        while (hasPrefix(model.methods(), name)) {
            name += "$";
        }
        prefix = name;
    }

    private static boolean hasPrefix(List<MethodModel> methods, String prefix) {
        return methods.stream()
                .anyMatch(candidate -> candidate.methodName().stringValue().startsWith(prefix));
    }

    void writeBodies(ClassBuilder builder, CodeTransform points) {
        int flags = ClassFile.ACC_PRIVATE | ClassFile.ACC_SYNTHETIC | (isStatic ? ClassFile.ACC_STATIC : 0);
        for (int index = 1; index < wrappers.size(); index++) {
            int next = index;
            builder.withMethodBody(
                    prefix + index, descriptor, flags, code -> WeaveRegistration.emitWrapCall(this, code, next));
        }
        builder.withMethod(
                prefix + wrappers.size(),
                descriptor,
                flags,
                body -> body.transformCode(method.code().orElseThrow(), points));
    }

    void invoke(CodeBuilder code, int index) {
        var target = wrappers.get(index);
        var result = descriptor.returnType();
        var kind = TypeKind.from(result);
        boolean returnsVoid = kind == TypeKind.VOID;
        var continuation = returnsVoid ? RUNNABLE : SUPPLIER;
        var erased = returnsVoid ? ConstantDescs.CD_void : ConstantDescs.CD_Object;
        var captured = isStatic ? descriptor : descriptor.insertParameterTypes(0, owner);
        var implementation = MethodHandleDesc.ofMethod(
                isStatic ? DirectMethodHandleDesc.Kind.STATIC : DirectMethodHandleDesc.Kind.VIRTUAL,
                owner,
                prefix + (index + 1),
                descriptor);
        var factory = DynamicCallSiteDesc.of(
                METAFACTORY,
                returnsVoid ? "run" : "get",
                captured.changeReturnType(continuation),
                MethodTypeDesc.of(erased),
                implementation,
                MethodTypeDesc.of(boxed(kind, result)));
        if (descriptor.parameterCount() > 0 && !descriptor.parameterType(0).isPrimitive()) {
            code.aload(code.parameterSlot(0));
        } else if (!isStatic) {
            code.aload(0);
        } else {
            code.aconst_null();
        }
        if (!isStatic) {
            code.aload(0);
        }
        for (int parameter = 0; parameter < descriptor.parameterCount(); parameter++) {
            code.loadLocal(TypeKind.from(descriptor.parameterType(parameter)), code.parameterSlot(parameter));
        }
        code.invokedynamic(factory);
        var signature = MethodTypeDesc.of(erased, ConstantDescs.CD_Object, continuation);
        var annotation = target.declaration();
        if (annotation != null) {
            var bootstrap = ConstantDescs.ofConstantBootstrap(
                    target.owner(), "bind", ConstantDescs.CD_Object, ConstantDescs.CD_String);
            code.ldc(DynamicConstantDesc.ofNamed(
                    bootstrap, "declaration", ConstantDescs.CD_Object, declaration(annotation)));
            signature = signature.insertParameterTypes(signature.parameterCount(), ConstantDescs.CD_Object);
        }
        code.invokestatic(target.owner(), target.name(), signature);
        if (!returnsVoid) {
            var boxed = boxed(kind, result);
            code.checkcast(boxed);
            if (result.isPrimitive()) {
                code.invokevirtual(boxed, result.displayName() + "Value", MethodTypeDesc.of(result));
            }
        }
        code.return_(kind);
    }

    private String declaration(ClassDesc selector) {
        var annotation = Stream.concat(
                        method.findAttribute(Attributes.runtimeInvisibleAnnotations()).stream()
                                .flatMap(attribute -> attribute.annotations().stream()),
                        method.findAttribute(Attributes.runtimeVisibleAnnotations()).stream()
                                .flatMap(attribute -> attribute.annotations().stream()))
                .filter(candidate -> candidate.classSymbol().equals(selector))
                .findFirst()
                .orElseThrow();
        var result = new StringJoiner(";");
        for (var element : annotation.elements()) {
            append(result, element.name().stringValue(), element.value());
        }
        return result.toString();
    }

    private static void append(StringJoiner target, String name, AnnotationValue value) {
        switch (value) {
            case AnnotationValue.OfEnum item ->
                target.add(name + "=" + item.constantName().stringValue());
            case AnnotationValue.OfBoolean flag -> target.add(name + "=" + flag.booleanValue());
            case AnnotationValue.OfArray array -> array.values().forEach(entry -> append(target, name, entry));
            default -> throw new IllegalArgumentException("A declaration can contain only enumerations and flags");
        }
    }

    private static ClassDesc boxed(TypeKind kind, ClassDesc type) {
        return switch (kind) {
            case BOOLEAN -> ConstantDescs.CD_Boolean;
            case BYTE -> ConstantDescs.CD_Byte;
            case SHORT -> ConstantDescs.CD_Short;
            case CHAR -> ConstantDescs.CD_Character;
            case INT -> ConstantDescs.CD_Integer;
            case LONG -> ConstantDescs.CD_Long;
            case FLOAT -> ConstantDescs.CD_Float;
            case DOUBLE -> ConstantDescs.CD_Double;
            case REFERENCE, VOID -> type;
        };
    }
}
