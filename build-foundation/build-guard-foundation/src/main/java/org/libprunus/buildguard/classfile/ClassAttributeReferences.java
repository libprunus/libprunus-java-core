package org.libprunus.buildguard.classfile;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Signature;
import java.lang.classfile.attribute.AnnotationDefaultAttribute;
import java.lang.classfile.attribute.ExceptionsAttribute;
import java.lang.classfile.attribute.PermittedSubclassesAttribute;
import java.lang.classfile.attribute.RecordAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleParameterAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleTypeAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleParameterAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleTypeAnnotationsAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.constant.ClassDesc;
import java.util.function.Consumer;

final class ClassAttributeReferences {
    private ClassAttributeReferences() {}

    static void read(AttributedElement element, Consumer<ClassDesc> types) {
        for (var attribute : element.attributes()) {
            switch (attribute) {
                case SignatureAttribute value -> {
                    if (element instanceof ClassModel) {
                        var declaration = value.asClassSignature();
                        declaration.typeParameters().forEach(parameter -> bounds(parameter, types));
                        signature(declaration.superclassSignature(), types);
                        declaration.superinterfaceSignatures().forEach(parent -> signature(parent, types));
                    } else if (element instanceof MethodModel) {
                        var method = value.asMethodSignature();
                        method.typeParameters().forEach(parameter -> bounds(parameter, types));
                        signature(method.result(), types);
                        method.arguments().forEach(argument -> signature(argument, types));
                        method.throwableSignatures().forEach(thrown -> signature(thrown, types));
                    } else signature(value.asTypeSignature(), types);
                }
                case ExceptionsAttribute declared ->
                    declared.exceptions().forEach(type -> types.accept(type.asSymbol()));
                case RuntimeVisibleAnnotationsAttribute visible ->
                    visible.annotations().forEach(item -> annotation(item, types));
                case RuntimeInvisibleAnnotationsAttribute invisible ->
                    invisible.annotations().forEach(item -> annotation(item, types));
                case RuntimeVisibleTypeAnnotationsAttribute visible ->
                    visible.annotations().forEach(item -> annotation(item.annotation(), types));
                case RuntimeInvisibleTypeAnnotationsAttribute invisible ->
                    invisible.annotations().forEach(item -> annotation(item.annotation(), types));
                case RuntimeVisibleParameterAnnotationsAttribute visible ->
                    visible.parameterAnnotations()
                            .forEach(parameter -> parameter.forEach(item -> annotation(item, types)));
                case RuntimeInvisibleParameterAnnotationsAttribute invisible ->
                    invisible
                            .parameterAnnotations()
                            .forEach(parameter -> parameter.forEach(item -> annotation(item, types)));
                case AnnotationDefaultAttribute fallback -> value(fallback.defaultValue(), types);
                case PermittedSubclassesAttribute permitted ->
                    permitted.permittedSubclasses().forEach(type -> types.accept(type.asSymbol()));
                case RecordAttribute record -> record.components().forEach(component -> read(component, types));
                default -> {}
            }
        }
    }

    private static void bounds(Signature.TypeParam parameter, Consumer<ClassDesc> types) {
        parameter.classBound().ifPresent(bound -> signature(bound, types));
        parameter.interfaceBounds().forEach(bound -> signature(bound, types));
    }

    private static void signature(Signature signature, Consumer<ClassDesc> types) {
        switch (signature) {
            case Signature.ArrayTypeSig array -> signature(array.componentSignature(), types);
            case Signature.ClassTypeSig declared -> {
                types.accept(declared.classDesc());
                declared.outerType().ifPresent(parent -> signature(parent, types));
                for (var argument : declared.typeArgs()) {
                    if (argument instanceof Signature.TypeArg.Bounded bounded) signature(bounded.boundType(), types);
                }
            }
            case Signature.BaseTypeSig ignored -> {}
            case Signature.TypeVarSig ignored -> {}
        }
    }

    private static void annotation(Annotation annotation, Consumer<ClassDesc> types) {
        types.accept(annotation.classSymbol());
        annotation.elements().forEach(element -> value(element.value(), types));
    }

    private static void value(AnnotationValue value, Consumer<ClassDesc> types) {
        switch (value) {
            case AnnotationValue.OfEnum constant -> types.accept(constant.classSymbol());
            case AnnotationValue.OfClass literal -> types.accept(literal.classSymbol());
            case AnnotationValue.OfAnnotation nested -> annotation(nested.annotation(), types);
            case AnnotationValue.OfArray array -> array.values().forEach(item -> value(item, types));
            case AnnotationValue.OfConstant ignored -> {}
        }
    }
}
