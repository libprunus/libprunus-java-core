package org.libprunus.core.plugin.aot.log

import java.lang.classfile.ClassFile
import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.ConstantDynamic
import net.bytebuddy.jar.asm.Label
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import net.bytebuddy.jar.asm.Type
import net.bytebuddy.matcher.ElementMatchers
import org.libprunus.core.log.runtime.LogLevel
import org.libprunus.core.plugin.aot.log.AotMethodLoggingTransformer.MethodLogContext
import org.libprunus.core.plugin.weaving.WeaveRegistration
import spock.lang.Specification

class MethodLoggingInsertionsSpec extends Specification {

    private static final TypeDescription FIXTURE_TYPE = TypeDescription.ForLoadedType.of(Fixture)

    private static MethodDescription fixtureMethod(String name) {
        FIXTURE_TYPE.getDeclaredMethods()
                .filter(ElementMatchers.named(name))
                .getOnly()
    }

    private static void inspect(MethodVisitor recorder, String name, LogLevel enter, LogLevel exit,
                                boolean returnSuppressed = false, String owner = "test/Fixture") {
        def method = fixtureMethod(name)
        def plan = new ClassPlanAssembler.MethodPlan(
                new ClassPlanAssembler.MethodKey(owner, name, method.descriptor),
                [] as long[], [] as long[], false, returnSuppressed, enter, exit)
        def request = new AotMethodLoggingTransformer.SyntheticMethodRequest(
                method, plan, new MethodLogContext("Fixture", name, enter, exit), "")
        def format = ClassFile.of(ClassFile.StackMapsOption.DROP_STACK_MAPS)
        def registration = new WeaveRegistration(format)
        MethodLoggingInsertions.register(registration, owner, request)
        def model = format.parse(ClassFileLocator.ForClassLoader.read(Fixture))
        def bytes = registration.transform(model, registration.actions())
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            MethodVisitor visitMethod(int access, String member, String descriptor, String signature, String[] exceptions) {
                member == name && descriptor == method.descriptor ? recorder : null
            }
        }, ClassReader.SKIP_FRAMES)
    }

    def "method entry includes the runtime guard and a call to the synthetic enter method"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.INFO, LogLevel.OFF)

        then:
        recording.staticCalls.any {
            it.owner == WeavingInternalNames.AOT_RUNTIME_INTERNAL_NAME &&
                it.name == "isEnabled" &&
                it.descriptor == "()Z"
        }

        and:
        recording.staticCalls.any { it.name == WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "voidNoArgs" }
    }

    def "disabling both log levels leaves the method without static calls to the logging runtime"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.OFF, LogLevel.OFF)

        then:
        !recording.staticCalls.any { it.owner == WeavingInternalNames.AOT_RUNTIME_INTERNAL_NAME }
    }

    def "preserves every typed return opcode after the matching store"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, methodName, LogLevel.OFF, LogLevel.INFO)

        then:
        recording.varInsns.any { it.opcode == expectedStoreOpcode }
        recording.insns.contains(returnOpcode)

        where:
        methodName          | returnOpcode      | expectedStoreOpcode
        "intReturn"         | Opcodes.IRETURN   | Opcodes.ISTORE
        "wideReturn"        | Opcodes.LRETURN   | Opcodes.LSTORE
        "floatReturn"       | Opcodes.FRETURN   | Opcodes.FSTORE
        "doubleReturn"      | Opcodes.DRETURN   | Opcodes.DSTORE
        "instanceReturnString" | Opcodes.ARETURN   | Opcodes.ASTORE
    }

    def "leaves the void return without a log call when exit is disabled"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.OFF, LogLevel.OFF)

        then:
        recording.insns.contains(Opcodes.RETURN)
        recording.staticCalls.isEmpty()
        recording.varInsns.findAll { it.opcode == Opcodes.ISTORE }.isEmpty()
    }

    def "typed returns pass through unchanged when exit logging is disabled"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, methodName, LogLevel.OFF, LogLevel.OFF)

        then:
        recording.insns.contains(returnOpcode)
        recording.varInsns.findAll { it.opcode == expectedStoreOpcode }.isEmpty()

        where:
        methodName     | returnOpcode      | expectedStoreOpcode
        "intReturn"    | Opcodes.IRETURN   | Opcodes.ISTORE
        "wideReturn"   | Opcodes.LRETURN   | Opcodes.LSTORE
        "floatReturn"  | Opcodes.FRETURN   | Opcodes.FSTORE
        "doubleReturn" | Opcodes.DRETURN   | Opcodes.DSTORE
    }

    def "should preserve return value through a fresh local via matching ISTORE and ILOAD instructions for typed returns"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, methodName, LogLevel.OFF, LogLevel.INFO, returnSuppressed)

        then:
        def stores = recording.varInsns.findAll { it.opcode == storeOpcode }
        def loads = recording.varInsns.findAll { it.opcode == loadOpcode }
        stores.size() == 1
        def slot = stores.first().var
        loads.count { it.var == slot } == expectedLoadCount
        recording.insns.contains(typedReturnOpcode)

        where:
        methodName   | typedReturnOpcode | storeOpcode    | loadOpcode    | returnSuppressed || expectedLoadCount
        "intReturn"  | Opcodes.IRETURN   | Opcodes.ISTORE | Opcodes.ILOAD | false         || 2
        "intReturn"  | Opcodes.IRETURN   | Opcodes.ISTORE | Opcodes.ILOAD | true          || 1
        "wideReturn" | Opcodes.LRETURN   | Opcodes.LSTORE | Opcodes.LLOAD | false         || 2
        "wideReturn" | Opcodes.LRETURN   | Opcodes.LSTORE | Opcodes.LLOAD | true          || 1
    }

    def "normal return emits final RETURN opcode when return type is void"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.OFF, LogLevel.INFO)

        then:
        recording.insns.last() == Opcodes.RETURN
        recording.varInsns.findAll { it.opcode == Opcodes.ILOAD }.isEmpty()
    }

    def "should call Logger isXxxEnabled matching the configured level on both enter guard and normal return"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "intReturn", enter, exit)

        then:
        def enterMatches = recording.interfaceCalls.findAll {
            it.owner == AsmDescriptors.LOGGER_INTERNAL_NAME && it.name == expectedEnterCheck
        }
        def exitMatches = recording.interfaceCalls.findAll {
            it.owner == AsmDescriptors.LOGGER_INTERNAL_NAME && it.name == expectedExitCheck
        }
        enterMatches.size() == expectedEnterCount
        exitMatches.size() == expectedExitCount

        where:
        enter          | exit           || expectedEnterCheck | expectedExitCheck | expectedEnterCount | expectedExitCount
        LogLevel.TRACE | LogLevel.WARN  || "isTraceEnabled"   | "isWarnEnabled"   | 1                  | 1
        LogLevel.DEBUG | LogLevel.ERROR || "isDebugEnabled"   | "isErrorEnabled"  | 1                  | 1
        LogLevel.INFO  | LogLevel.INFO  || "isInfoEnabled"    | "isInfoEnabled"   | 2                  | 2
        LogLevel.OFF   | LogLevel.INFO  || "isTraceEnabled"   | "isInfoEnabled"   | 0                  | 1
        LogLevel.INFO  | LogLevel.OFF   || "isInfoEnabled"    | "isTraceEnabled"  | 1                  | 0
    }

    def "the entry guard checks LogRuntime.isEnabled before Logger.isInfoEnabled"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.INFO, LogLevel.OFF)

        then:
        def runtimeGuardPos = recording.methodCalls.findIndexOf {
            it.opcode == Opcodes.INVOKESTATIC &&
                it.owner == WeavingInternalNames.AOT_RUNTIME_INTERNAL_NAME &&
                it.name == "isEnabled"
        }
        def loggerGuardPos = recording.methodCalls.findIndexOf {
            it.opcode == Opcodes.INVOKEINTERFACE &&
                it.owner == AsmDescriptors.LOGGER_INTERNAL_NAME &&
                it.name == "isInfoEnabled"
        }
        runtimeGuardPos >= 0
        loggerGuardPos >= 0
        runtimeGuardPos < loggerGuardPos
    }

    def "should push original parameters starting at slot 1 for instance methods and advance two slots for wide-typed parameters"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "wideReturn", LogLevel.INFO, LogLevel.OFF)

        then:
        def doubleLoads = recording.varInsns.findAll { it.opcode == Opcodes.DLOAD }
        doubleLoads.size() == 1
        doubleLoads[0].var == 1

        and:
        !recording.varInsns.any { it.opcode == Opcodes.DLOAD && it.var == 0 }
        !recording.varInsns.any { it.opcode == Opcodes.ILOAD && it.var == 0 }
    }

    def "a static method loads its integer argument from slot zero"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "staticMethod", LogLevel.INFO, LogLevel.OFF)

        then:
        def intLoads = recording.varInsns.findAll { it.opcode == Opcodes.ILOAD }
        intLoads.size() == 2
        intLoads.every { it.var == 0 }
    }

    def "a parameterless instance method has no local variable loads"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.INFO, LogLevel.OFF)

        then:
        !recording.varInsns.any {
            it.opcode in [Opcodes.ILOAD, Opcodes.LLOAD, Opcodes.FLOAD, Opcodes.DLOAD, Opcodes.ALOAD]
        }
    }

    def "should emit LDC ConstantDynamic AOT_LOGGER with condyLoggerFactory bootstrap when enter logging is enabled"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.INFO, LogLevel.OFF)

        then:
        def condy = recording.ldcArgs.find { it instanceof ConstantDynamic } as ConstantDynamic
        condy.name == "AOT_LOGGER"
        condy.descriptor == Type.getObjectType(AsmDescriptors.LOGGER_INTERNAL_NAME).getDescriptor()
        condy.bootstrapMethod.owner == WeavingInternalNames.AOT_RUNTIME_INTERNAL_NAME
        condy.bootstrapMethod.name == "condyLoggerFactory"

        and:
        condy.bootstrapMethod.tag == Opcodes.H_INVOKESTATIC
        condy.bootstrapMethod.desc == "(Ljava/lang/invoke/MethodHandles\$Lookup;Ljava/lang/String;Ljava/lang/Class;Ljava/lang/String;)Lorg/slf4j/Logger;"

        and:
        recording.invokeDynamicNames.findAll { it == "isEnabled" }.isEmpty()
    }

    def "the logger constant bootstrap receives the binary class name as its only static argument"() {
        given:
        def recording = new RecordingMethodVisitor()

        when:
        inspect(recording, "voidNoArgs", LogLevel.INFO, LogLevel.OFF, false, "org/example/MyService")

        then:
        def condy = recording.ldcArgs.find { it instanceof ConstantDynamic } as ConstantDynamic
        condy.bootstrapMethodArgumentCount == 1
        condy.getBootstrapMethodArgument(0) == "org.example.MyService"
    }

    private static class RecordingMethodVisitor extends MethodVisitor {
        List<String> invokeDynamicNames = []
        List<Map> staticCalls = []
        List<Map> interfaceCalls = []
        List<Map> methodCalls = []
        List<Map> varInsns = []
        List<Integer> insns = []
        List<Object> ldcArgs = []

        RecordingMethodVisitor() { super(Opcodes.ASM9) }

        @Override
        void visitInvokeDynamicInsn(String name, String descriptor,
                                    net.bytebuddy.jar.asm.Handle bootstrapMethod, Object... bootstrapMethodArguments) {
            invokeDynamicNames << name
        }

        @Override
        void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            methodCalls << [opcode: opcode, owner: owner, name: name, descriptor: descriptor]
            if (opcode == Opcodes.INVOKESTATIC) {
                staticCalls << [owner: owner, name: name, descriptor: descriptor]
            } else if (opcode == Opcodes.INVOKEINTERFACE) {
                interfaceCalls << [owner: owner, name: name, descriptor: descriptor]
            }
        }

        @Override
        void visitVarInsn(int opcode, int var) {
            varInsns << [opcode: opcode, var: var]
        }

        @Override
        void visitInsn(int opcode) {
            insns << opcode
        }


        @Override
        void visitLabel(Label label) {}

        @Override
        void visitLdcInsn(Object value) {
            ldcArgs << value
        }

        @Override
        void visitMaxs(int maxStack, int maxLocals) {}

    }

    @groovy.transform.CompileStatic
    static class Fixture {
        void voidNoArgs() {}

        String instanceReturnString(int a, int b) { "" }

        int intReturn(int x) { return x }

        long wideReturn(double d) { return 0L }

        float floatReturn() { 0f }

        double doubleReturn() { 0d }

        static int staticMethod(int x) { return x }
    }
}
