package org.libprunus.core.plugin.aot.log;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.function.Consumer;
import org.libprunus.core.log.runtime.LogLevel;
import org.libprunus.core.plugin.aot.log.AotMethodLoggingTransformer.SyntheticMethodRequest;
import org.libprunus.core.plugin.weaving.WeaveRegistration;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Insert;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Point;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Selection;

final class MethodLoggingInsertions {

    private static final ClassDesc RUNTIME = ClassDesc.ofInternalName(WeavingInternalNames.AOT_RUNTIME_INTERNAL_NAME);
    private static final ClassDesc LOGGER = ClassDesc.ofInternalName(AsmDescriptors.LOGGER_INTERNAL_NAME);
    private static final MethodTypeDesc ENABLED = MethodTypeDesc.of(ConstantDescs.CD_boolean);
    private static final MethodTypeDesc EVENT =
            MethodTypeDesc.of(ConstantDescs.CD_void, LOGGER, ConstantDescs.CD_String, ConstantDescs.CD_String);

    private MethodLoggingInsertions() {}

    static void register(WeaveRegistration registration, String className, SyntheticMethodRequest request) {
        var method = request.method();
        var context = request.context();
        boolean returnSuppressed = request.methodPlan().returnSuppressed();
        var plan = LightweightInjectionPlanFactory.plan(method, request.overloadSuffix(), returnSuppressed);
        Selection matches = candidate -> candidate.methodName().equalsString(method.getInternalName())
                && candidate.methodType().equalsString(method.getDescriptor());
        ClassDesc owner = ClassDesc.ofInternalName(className);
        if (context.enterEmitted()) {
            registration.insert(
                    matches,
                    Point.ENTRY,
                    new Insert(
                            Point.ENTRY,
                            (code, site) -> emitLoggerGuardAndInvoke(code, owner, context.enterLogLevel(), guarded -> {
                                var descriptor = site.method().methodTypeSymbol();
                                for (int index = 0; index < descriptor.parameterCount(); index++) {
                                    guarded.loadLocal(
                                            TypeKind.from(descriptor.parameterType(index)),
                                            guarded.parameterSlot(index));
                                }
                                guarded.invokestatic(
                                        owner,
                                        plan.syntheticEnterName(),
                                        MethodTypeDesc.ofDescriptor(plan.syntheticEnterDescriptor()));
                            })));
        }
        if (context.exitEmitted()) {
            registration.insert(
                    matches,
                    Point.RETURN,
                    new Insert(
                            Point.RETURN,
                            (code, site) -> emitLoggerGuardAndInvoke(code, owner, context.exitLogLevel(), guarded -> {
                                if (!returnSuppressed && site.valueSlot() >= 0) {
                                    guarded.loadLocal(
                                            TypeKind.from(site.method()
                                                    .methodTypeSymbol()
                                                    .returnType()),
                                            site.valueSlot());
                                }
                                guarded.invokestatic(
                                        owner,
                                        plan.syntheticExitName(),
                                        MethodTypeDesc.ofDescriptor(plan.syntheticExitDescriptor()));
                            })));
        }
    }

    static Insert event(Point point, LogLevel level, ClassDesc target, String methodName, ClassDesc facts) {
        return new Insert(point, (code, site) -> {
            var owner = site.method().parent().orElseThrow().thisClass().asSymbol();
            emitLoggerGuardAndInvoke(code, owner, level, guarded -> {
                if (facts.equals(ConstantDescs.CD_Void)) {
                    guarded.ldc(owner.displayName())
                            .ldc(site.method().methodName().stringValue())
                            .invokestatic(target, methodName, EVENT);
                } else {
                    // The guard has already loaded the logger. Keep it as the first constructor argument.
                    guarded.new_(facts)
                            .dup_x1()
                            .swap()
                            .ldc(owner.displayName())
                            .ldc(site.method().methodName().stringValue())
                            .invokespecial(facts, "<init>", EVENT)
                            .invokestatic(target, methodName, MethodTypeDesc.of(ConstantDescs.CD_void, facts));
                }
            });
        });
    }

    static DynamicConstantDesc<?> logger(ClassDesc owner) {
        var bootstrap =
                ConstantDescs.ofConstantBootstrap(RUNTIME, "condyLoggerFactory", LOGGER, ConstantDescs.CD_String);
        return DynamicConstantDesc.ofNamed(
                bootstrap,
                "AOT_LOGGER",
                LOGGER,
                owner.descriptorString()
                        .substring(1, owner.descriptorString().length() - 1)
                        .replace('/', '.'));
    }

    private static void emitLoggerGuardAndInvoke(
            CodeBuilder code, ClassDesc owner, LogLevel level, Consumer<CodeBuilder> invoke) {
        if (level == LogLevel.OFF) {
            return;
        }
        var skip = code.newLabel();
        var logger = logger(owner);
        code.invokestatic(RUNTIME, "isEnabled", ENABLED)
                .ifeq(skip)
                .ldc(logger)
                .invokeinterface(LOGGER, level.isEnabledMethodName(), ENABLED)
                .ifeq(skip)
                .ldc(logger);
        invoke.accept(code);
        code.labelBinding(skip);
    }
}
