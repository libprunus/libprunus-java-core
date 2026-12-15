package org.libprunus.core.plugin.aot.log;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.description.field.FieldDescription.InDefinedShape;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.pool.TypePool;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.plugin.weaving.WeaveRegistration;

final class MethodPipeline extends AsmVisitorWrapper.AbstractBase {
    private final @Nullable RegistryRouteGraph logging;
    private final RegisteredActions actions;

    MethodPipeline(@Nullable RegistryRouteGraph logging, RegisteredActions actions) {
        this.logging = logging;
        this.actions = actions;
    }

    @Override
    public int mergeWriter(int flags) {
        return flags | ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS;
    }

    @Override
    public ClassVisitor wrap(
            TypeDescription type,
            ClassVisitor output,
            Implementation.Context context,
            TypePool pool,
            FieldList<InDefinedShape> fields,
            MethodList<?> methods,
            int writerFlags,
            int readerFlags) {
        // The outer writer resolves application hierarchies with the build's type pool.
        var format = ClassFile.of(ClassFile.StackMapsOption.DROP_STACK_MAPS);
        var registration = new WeaveRegistration(format);
        var buffer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        ClassVisitor sink = new ClassVisitor(Opcodes.ASM9, buffer) {
            @Override
            public void visitEnd() {
                super.visitEnd();
                actions.register(registration);
                var model = format.parse(buffer.toByteArray());
                if (actions.selectsLogger(type)) {
                    var selector = WeaveRegistration.Selection.annotated(
                            ClassDesc.of(LogRegistry.LoggerSource.class.getName()));
                    var logger =
                            MethodLoggingInsertions.logger(model.thisClass().asSymbol());
                    var bytes = format.transformClass(model, (builder, element) -> {
                        if (element instanceof MethodModel method && selector.test(method)) {
                            builder.transformMethod(method, (target, member) -> {
                                if (member instanceof CodeModel) {
                                    target.withCode(code -> code.ldc(logger).areturn());
                                } else {
                                    target.with(member);
                                }
                            });
                        } else {
                            builder.with(element);
                        }
                    });
                    model = format.parse(bytes);
                }
                var transformed = registration.transform(model, registration.actions());
                new ClassReader(transformed).accept(output, ClassReader.SKIP_FRAMES);
            }
        };
        return logging == null
                ? sink
                : new AotMethodLoggingTransformer(logging, registration)
                        .wrap(type, sink, context, pool, fields, methods, writerFlags, readerFlags);
    }
}
