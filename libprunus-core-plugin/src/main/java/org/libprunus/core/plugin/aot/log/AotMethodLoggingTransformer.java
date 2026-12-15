package org.libprunus.core.plugin.aot.log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.description.field.FieldDescription.InDefinedShape;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.pool.TypePool;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.log.runtime.LogLevel;
import org.libprunus.core.plugin.weaving.WeaveRegistration;

final class AotMethodLoggingTransformer extends AsmVisitorWrapper.AbstractBase {

    private final RegistryRouteGraph routeGraph;
    private final WeaveRegistration registration;

    AotMethodLoggingTransformer(RegistryRouteGraph routeGraph, WeaveRegistration registration) {
        this.registration = registration;
        this.routeGraph = routeGraph;
    }

    @Override
    public int mergeWriter(int flags) {
        return flags | ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS;
    }

    @Override
    public ClassVisitor wrap(
            TypeDescription instrumentedType,
            ClassVisitor classVisitor,
            Implementation.Context implementationContext,
            TypePool typePool,
            FieldList<InDefinedShape> fields,
            MethodList<?> methods,
            int writerFlags,
            int readerFlags) {
        MethodLoggingRule rule = routeGraph.methodRuleFor(instrumentedType);
        Set<String> overloadedNames = MethodOverloadResolver.detectOverloadedNames(routeGraph, instrumentedType);
        return new AotMethodLoggingClassVisitor(
                classVisitor, routeGraph, instrumentedType, rule, overloadedNames, methods, registration);
    }

    static String replaceControlCharacters(String text) {
        int firstBad = -1;
        for (int index = 0; index < text.length(); index++) {
            if (Character.isISOControl(text.charAt(index))) {
                firstBad = index;
                break;
            }
        }
        if (firstBad == -1) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length());
        builder.append(text, 0, firstBad);
        for (int index = firstBad; index < text.length(); index++) {
            char value = text.charAt(index);
            builder.append(Character.isISOControl(value) ? '?' : value);
        }
        return builder.toString();
    }

    record SyntheticMethodRequest(
            MethodDescription method,
            ClassPlanAssembler.MethodPlan methodPlan,
            MethodLogContext context,
            String overloadSuffix) {}

    static final class MethodLogContext {
        private final String renderedClassName;
        private final String renderedMethodName;
        private final LogLevel enterLogLevel;
        private final LogLevel exitLogLevel;
        private final boolean enterEmitted;
        private final boolean exitEmitted;

        MethodLogContext(
                String renderedClassName, String renderedMethodName, LogLevel enterLogLevel, LogLevel exitLogLevel) {
            this.renderedClassName = renderedClassName;
            this.renderedMethodName = renderedMethodName;
            this.enterLogLevel = enterLogLevel;
            this.exitLogLevel = exitLogLevel;
            enterEmitted = emits(enterLogLevel);
            exitEmitted = emits(exitLogLevel);
        }

        private static boolean emits(LogLevel level) {
            return level != LogLevel.OFF;
        }

        String renderedClassName() {
            return renderedClassName;
        }

        String renderedMethodName() {
            return renderedMethodName;
        }

        LogLevel enterLogLevel() {
            return enterLogLevel;
        }

        LogLevel exitLogLevel() {
            return exitLogLevel;
        }

        boolean enterEmitted() {
            return enterEmitted;
        }

        boolean exitEmitted() {
            return exitEmitted;
        }
    }

    private static final class AotMethodLoggingClassVisitor extends ClassVisitor {
        private final RegistryRouteGraph routeGraph;
        private final TypeDescription instrumentedType;
        private final String classInternalName;
        private final LogLevel enterLogLevel;
        private final LogLevel exitLogLevel;
        private final List<FieldExtractorRef> fieldExtractors;
        private final Set<String> overloadedNames;
        private final Map<String, MethodDescription> methodLookup;
        private final WeaveRegistration registration;
        private final List<SyntheticMethodRequest> syntheticRequests = new ArrayList<>();

        private AotMethodLoggingClassVisitor(
                ClassVisitor delegate,
                RegistryRouteGraph routeGraph,
                TypeDescription instrumentedType,
                MethodLoggingRule rule,
                Set<String> overloadedNames,
                MethodList<?> methods,
                WeaveRegistration registration) {

            super(Opcodes.ASM9, delegate);
            this.registration = registration;
            this.routeGraph = routeGraph;
            this.instrumentedType = instrumentedType;
            this.classInternalName = instrumentedType.getInternalName();
            this.enterLogLevel = rule.entryLevel();
            this.exitLogLevel = rule.exitLevel();
            this.fieldExtractors = rule.fieldExtractors();
            this.overloadedNames = overloadedNames;
            this.methodLookup = new HashMap<>();
            for (MethodDescription methodDescription : methods) {
                methodLookup.put(
                        methodDescription.getInternalName() + methodDescription.getDescriptor(), methodDescription);
            }
        }

        @Override
        public @Nullable MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if (WeavingInternalNames.isSyntheticMethodName(name)) {
                return null;
            }
            MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
            MethodDescription method = methodLookup.get(name + descriptor);
            if (method == null) {
                return delegate;
            }
            MethodNode methodNode = routeGraph.findDeclaredMethodNode(instrumentedType, name, descriptor);
            if (methodNode == null || !routeGraph.shouldEmitEnterExitFor(methodNode)) {
                return delegate;
            }
            MethodLogContext context = new MethodLogContext(
                    replaceControlCharacters(routeGraph.declaringClassSimpleNameFor(method)),
                    replaceControlCharacters(method.getName()),
                    enterLogLevel,
                    exitLogLevel);
            String overloadSuffix = overloadedNames.contains(method.getInternalName())
                    ? MethodOverloadResolver.buildOverloadSuffix(method)
                    : "";
            ClassPlanAssembler.MethodPlan methodPlan =
                    ClassPlanAssembler.assembleFromRouteGraph(method, methodNode, enterLogLevel, exitLogLevel);
            var request = new SyntheticMethodRequest(method, methodPlan, context, overloadSuffix);
            syntheticRequests.add(request);
            MethodLoggingInsertions.register(registration, classInternalName, request);
            return delegate;
        }

        @Override
        public void visitEnd() {
            if (!fieldExtractors.isEmpty()) {
                SyntheticMethodEmitter.emitEnrichMethod(cv, fieldExtractors);
            }
            for (SyntheticMethodRequest request : syntheticRequests) {
                if (request.context().enterEmitted()) {
                    SyntheticEnterEmitter.emit(cv, classInternalName, request, fieldExtractors);
                }
                if (request.context().exitEmitted()) {
                    SyntheticExitEmitter.emit(cv, classInternalName, request, fieldExtractors);
                }
            }
            super.visitEnd();
        }
    }
}
