package org.libprunus.buildguard.classfile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.DynamicConstantPoolEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.constantpool.MethodTypeEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.instruction.ConstantInstruction.LoadConstantInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;

public record BytecodeReferences(List<Reference> references) {
    public static final FactKey<BytecodeReferences> KEY = new FactKey<>(
            InputKind.CLASS_FILES, "classfile-member-sites", "classfile-member-sites/v1", BytecodeReferences.class);

    public record Reference(Symbol site, Symbol target) {}

    public BytecodeReferences {
        references = List.copyOf(references);
    }

    public static BytecodeReferences read(Path snapshot, Set<String> binaryNames) {
        var references = new LinkedHashSet<Reference>();
        var reader = ClassFile.of();
        for (var binary : new TreeSet<>(binaryNames)) {
            var file = snapshot.resolve(binary.replace('.', '/') + ".class");
            try {
                var type = reader.parse(file);
                if (!binary.equals(type.thisClass().asInternalName().replace('/', '.'))) {
                    throw new IllegalArgumentException("Class file identity differs from its snapshot entry");
                }
                collectMemberSiteReferences(type, references);
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot read snapshot class", failure);
            }
        }
        return new BytecodeReferences(List.copyOf(references));
    }

    private static Symbol site(String binary, MethodModel method) {
        return new Symbol(
                SymbolKind.MEMBER,
                binary + "#" + method.methodName().stringValue()
                        + method.methodType().stringValue());
    }

    private static void collectMemberSiteReferences(ClassModel type, Set<Reference> references) {
        String binary = type.thisClass().asInternalName().replace('/', '.');
        for (var method : type.methods()) {
            var site = site(binary, method);
            method.code().ifPresent(body -> {
                var constants = new ArrayDeque<PoolEntry>();
                for (var instruction : body) {
                    switch (instruction) {
                        case InvokeInstruction call -> constants.add(call.method());
                        case FieldInstruction access -> constants.add(access.field());
                        case InvokeDynamicInstruction call -> constants.add(call.invokedynamic());
                        case LoadConstantInstruction load -> constants.add(load.constantEntry());
                        default -> {}
                    }
                }
                collect(site, constants, references);
            });
        }
    }

    public static BytecodeReferences read(ClassModel type) {
        var references = new LinkedHashSet<Reference>();
        collectMemberSiteReferences(type, references);
        var complete = new LinkedHashSet<Reference>();
        for (var reference : references) {
            String key = reference.target().canonicalKey();
            int member = key.indexOf('#');
            if (member >= 0) {
                String owner = key.substring(0, member);
                if (owner.startsWith("[")) {
                    type(reference.site(), ClassDesc.ofDescriptor(owner.replace('.', '/')), complete);
                    continue;
                }
                complete.add(new Reference(reference.site(), new Symbol(SymbolKind.TYPE, owner)));
            }
            complete.add(reference);
        }
        String binary = type.thisClass().asInternalName().replace('/', '.');
        var declaration = new Symbol(SymbolKind.TYPE, binary);
        ClassAttributeReferences.read(type, descriptor -> type(declaration, descriptor, complete));
        type.superclass().ifPresent(parent -> type(declaration, parent.asSymbol(), complete));
        type.interfaces().forEach(parent -> type(declaration, parent.asSymbol(), complete));
        for (var field : type.fields()) {
            var site = new Symbol(
                    SymbolKind.MEMBER,
                    binary + "#" + field.fieldName().stringValue()
                            + field.fieldType().stringValue());
            ClassAttributeReferences.read(field, descriptor -> type(site, descriptor, complete));
            descriptor(site, field.fieldType().stringValue(), complete);
        }
        for (var method : type.methods()) {
            var site = site(binary, method);
            ClassAttributeReferences.read(method, descriptor -> type(site, descriptor, complete));
            descriptor(site, method.methodType().stringValue(), complete);
            method.code().ifPresent(body -> {
                ClassAttributeReferences.read(body, descriptor -> type(site, descriptor, complete));
                for (var instruction : body)
                    switch (instruction) {
                        case ExceptionCatch handler ->
                            handler.catchType().ifPresent(entry -> type(site, entry.asSymbol(), complete));
                        case NewObjectInstruction allocation ->
                            type(site, allocation.className().asSymbol(), complete);
                        case TypeCheckInstruction check ->
                            type(site, check.type().asSymbol(), complete);
                        case NewReferenceArrayInstruction allocation ->
                            type(site, allocation.componentType().asSymbol(), complete);
                        case NewMultiArrayInstruction allocation ->
                            type(site, allocation.arrayType().asSymbol(), complete);
                        default -> {}
                    }
            });
        }
        return new BytecodeReferences(List.copyOf(complete));
    }

    private static void collect(Symbol site, ArrayDeque<PoolEntry> constants, Set<Reference> references) {
        var visited = new HashSet<Integer>();
        while (!constants.isEmpty()) {
            var constant = constants.removeFirst();
            if (!visited.add(constant.index())) {
                continue;
            }
            switch (constant) {
                case MemberRefEntry member -> {
                    String owner = member.owner().asInternalName().replace('/', '.');
                    String descriptor = member.type().stringValue();
                    references.add(new Reference(
                            site,
                            new Symbol(
                                    SymbolKind.MEMBER,
                                    owner + "#" + member.name().stringValue() + descriptor)));
                    descriptor(site, descriptor, references);
                }
                case DynamicConstantPoolEntry dynamic -> {
                    descriptor(site, dynamic.type().stringValue(), references);
                    var bootstrap = dynamic.bootstrap();
                    constants.add(bootstrap.bootstrapMethod());
                    constants.addAll(bootstrap.arguments());
                }
                case MethodHandleEntry handle -> constants.add(handle.reference());
                case ClassEntry type -> type(site, type.asSymbol(), references);
                case MethodTypeEntry signature ->
                    descriptor(site, signature.descriptor().stringValue(), references);
                default -> {}
            }
        }
    }

    private static void descriptor(Symbol site, String descriptor, Set<Reference> references) {
        if (descriptor.charAt(0) == '(') {
            var signature = MethodTypeDesc.ofDescriptor(descriptor);
            type(site, signature.returnType(), references);
            signature.parameterList().forEach(parameter -> type(site, parameter, references));
        } else {
            type(site, ClassDesc.ofDescriptor(descriptor), references);
        }
    }

    private static void type(Symbol site, ClassDesc descriptor, Set<Reference> references) {
        var component = descriptor;
        while (component.isArray()) {
            component = Objects.requireNonNull(component.componentType());
        }
        if (component.isClassOrInterface()) {
            String name = component.descriptorString();
            references.add(new Reference(
                    site,
                    new Symbol(
                            SymbolKind.TYPE,
                            name.substring(1, name.length() - 1).replace('/', '.'))));
        }
    }
}
