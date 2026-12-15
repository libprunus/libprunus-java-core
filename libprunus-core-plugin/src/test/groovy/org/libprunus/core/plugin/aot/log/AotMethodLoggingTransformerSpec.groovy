package org.libprunus.core.plugin.aot.log

import java.lang.classfile.ClassFile
import java.util.Collections
import java.util.Optional
import net.bytebuddy.description.annotation.AnnotationList
import net.bytebuddy.description.field.FieldList
import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.method.MethodList
import net.bytebuddy.description.method.ParameterList
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.description.type.TypeList
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.implementation.Implementation
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.ClassWriter
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import net.bytebuddy.pool.TypePool
import org.libprunus.core.log.runtime.LogLevel
import org.libprunus.core.plugin.aot.log.fixture.typenodebuilder.PlainOuter
import org.libprunus.core.plugin.weaving.WeaveRegistration
import spock.lang.Specification

class AotMethodLoggingTransformerSpec extends Specification {

    private static final String BINARY_NAME = "sample.App"
    private static final String INTERNAL_NAME = BINARY_NAME.replace('.', '/')
    private static final String CLASS_NAME = "App"
    private static final int COMPUTE_MASK = ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS

    def "mergeWriter ORs incoming flags with COMPUTE_FRAMES and COMPUTE_MAXS and preserves non-mask bits"() {
        given:
        def transformer = new AotMethodLoggingTransformer(routeGraphEmpty(), new WeaveRegistration(ClassFile.of()))

        when:
        int result = transformer.mergeWriter(flags)

        then:
        (result & COMPUTE_MASK) == COMPUTE_MASK
        (result & ~COMPUTE_MASK) == (flags & ~COMPUTE_MASK)

        where:
        flags << [
            0,
            ClassWriter.COMPUTE_FRAMES,
            ClassWriter.COMPUTE_MAXS,
            ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS,
            ClassWriter.COMPUTE_FRAMES | 0xFF00,
        ]
    }

    def "wrap initializes the internal class name that ASM supplies to visit for #fixtureType.simpleName"() {
        given:
        def transformer = new AotMethodLoggingTransformer(routeGraphEmpty(), new WeaveRegistration(ClassFile.of()))
        def typeDescription = TypeDescription.ForLoadedType.of(fixtureType)
        def visitedNames = []
        def recordingVisitor = new ClassVisitor(Opcodes.ASM9) {
            @Override
            void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                visitedNames << name
            }
        }
        def reader = new ClassReader(ClassFileLocator.ForClassLoader.read(fixtureType))
        def classVisitor = wrapWithoutBuildContext(
                transformer, recordingVisitor, new MethodList.Empty<>(), typeDescription)
        def nameBeforeVisit = classVisitor.classInternalName

        when:
        reader.accept(classVisitor, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES)

        then:
        visitedNames.size() == 1
        nameBeforeVisit == visitedNames.first()
        classVisitor.classInternalName == nameBeforeVisit

        where:
        fixtureType << [PlainOuter, PlainOuter.PlainInner]
    }

    def "replaceControlCharacters returns the same reference when no control characters are present"() {
        given:
        def input = "com.example.MyService"

        when:
        def result = AotMethodLoggingTransformer.replaceControlCharacters(input)

        then:
        result.is(input)
    }

    def "replaceControlCharacters replaces ISO control characters with question marks and produces a new instance"() {
        when:
        def result = AotMethodLoggingTransformer.replaceControlCharacters(text)

        then:
        result == expected
        !result.is(text)

        where:
        text                        || expected
        "a\u0007b"                  || "a?b"
        "a\u0008b"                  || "a?b"
        "a\u0007b\u0008c"           || "a?b?c"
        "\u0007leading"             || "?leading"
        "trailing\u0007"            || "trailing?"
        "a\u001Fb"                  || "a?b"
        "EndCtrl\n"                 || "EndCtrl?"
        "\t\r\n"                    || "???"
    }

    def "replaceControlCharacters returns the same empty string reference for an empty input"() {
        given:
        def input = ""

        when:
        def result = AotMethodLoggingTransformer.replaceControlCharacters(input)

        then:
        result.is(input)
    }

    def "visitMethod returns null for a pre-existing synthetic enter method"() {
        given:
        def graph = realGraph([])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def classVisitor = wrapWithoutBuildContext(transformer, recordingClassVisitor(recordedNames), emptyMethodList())
        def syntheticName = WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "doWork\$void"

        when:
        def result = classVisitor.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                syntheticName, "()V", null, null)

        then:
        result == null
        !recordedNames.contains(syntheticName)
    }

    def "visitMethod returns null for a pre-existing synthetic exit method"() {
        given:
        def graph = realGraph([])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def classVisitor = wrapWithoutBuildContext(transformer, recordingClassVisitor(recordedNames), emptyMethodList())
        def syntheticName = WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "doWork\$void"

        when:
        def result = classVisitor.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                syntheticName, "()V", null, null)

        then:
        result == null
        !recordedNames.contains(syntheticName)
    }

    def "visitMethod still produces a downstream MethodVisitor for ordinary method names alongside synthetic name short circuit"() {
        given:
        def graph = realGraph([])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def classVisitor = wrapWithoutBuildContext(transformer, recordingClassVisitor(recordedNames), emptyMethodList())

        when:
        def result = classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)

        then:
        result instanceof MethodVisitor
        recordedNames.contains("doWork")
    }

    def "visitMethod returns the underlying delegate when the method is not in the instrumented method list"() {
        given:
        def methodNode = realMethodNode("doWork", "()V")
        def graph = realGraph([methodNode])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def (sentinel, wrappedClassVisitor) = sentinelAndDelegate()
        def methods = Stub(MethodList) { iterator() >> { [].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, wrappedClassVisitor, methods)

        expect:
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null).is(sentinel)
    }

    def "visitMethod returns the underlying delegate when the method node marks the shape ineligible for enter exit emission"() {
        given:
        def methodNode = realMethodNode("doWork", "()V", false)
        def graph = realGraph([methodNode])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def (sentinel, wrappedClassVisitor) = sentinelAndDelegate()
        def methodDescStub = nonBridgeMethodDescStub("doWork", "()V")
        def methods = Stub(MethodList) { iterator() >> { [methodDescStub].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, wrappedClassVisitor, methods)

        expect:
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null).is(sentinel)
    }

    def "visitMethod registers both logging points for an eligible ordinary method"() {
        given:
        def methodNode = realMethodNode("doWork", "()V")
        def graph = realGraph([methodNode])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def (sentinel, wrappedClassVisitor) = sentinelAndDelegate()
        def methodDescStub = nonBridgeMethodDescStub("doWork", "()V")
        def methods = Stub(MethodList) { iterator() >> { [methodDescStub].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, wrappedClassVisitor, methods)

        when:
        def result = classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)

        then:
        result.is(sentinel)
        classVisitor.registration.actions().size() == 2
    }

    def "visitMethod routes className and methodName through replaceControlCharacters when building MethodLogContext"() {
        given:
        def graph = realGraphWithDeclaringSimpleName(
                [realMethodNode("do\u0008Work", "()V")], "App\u0007Ctrl")
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def methodDescStub = nonBridgeMethodDescStub("do\u0008Work", "()V")
        def methods = Stub(MethodList) { iterator() >> { [methodDescStub].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, recordingClassVisitor([]), methods)

        when:
        classVisitor.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, INTERNAL_NAME, null, "java/lang/Object", null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "do\u0008Work", "()V", null, null)

        then:
        classVisitor.syntheticRequests.size() == 1
        def context = classVisitor.syntheticRequests[0].context()
        context.renderedClassName() == "App?Ctrl"
        context.renderedMethodName() == "do?Work"
        !context.renderedClassName().contains("\u0007")
        !context.renderedMethodName().contains("\u0008")
    }

    def "visitMethod emits synthetic name without overload suffix when the method has no eligible overload"() {
        given:
        def graph = realGraph([realMethodNode("doWork", "()V")])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def recordingVisitor = recordingClassVisitor(recordedNames)
        def methodDescStub = nonBridgeMethodDescStub("doWork", "()V")
        def methods = Stub(MethodList) { iterator() >> { [methodDescStub].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, recordingVisitor, methods)

        when:
        classVisitor.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, INTERNAL_NAME, null, "java/lang/Object", null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)
        classVisitor.visitEnd()

        then:
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "doWork")
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "doWork")
        !recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "doWork\$void\$void")
        !recordedNames.contains(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "doWork\$void\$void")
    }

    def "visitEnd emits enrich and synthetic enter and exit declarations and bodies according to log levels and extractor configuration"() {
        given:
        def graph = realGraph([realMethodNode("doWork", "()V")], enterLevel, exitLevel, fieldExtractors)
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def recordedBodies = []
        def recordingVisitor = recordingClassVisitor(recordedNames, recordedBodies)
        def methodDescStub = nonBridgeMethodDescStub("doWork", "()V")
        def methods = Stub(MethodList) { iterator() >> { [methodDescStub].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, recordingVisitor, methods)

        when:
        classVisitor.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, INTERNAL_NAME, null, "java/lang/Object", null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)
        classVisitor.visitEnd()

        then:
        verifyAll {
            recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENRICH_METHOD) == enrichEmitted
            recordedNames.any { it.startsWith(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX) } == enterEmitted
            recordedNames.any { it.startsWith(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX) } == exitEmitted
            recordedBodies.size() == [enrichEmitted, enterEmitted, exitEmitted].count(true)
            recordedBodies == recordedNames.findAll { it != "doWork" }
        }

        where:
        enterLevel     | exitLevel      | fieldExtractors                                                                                  || enrichEmitted | enterEmitted | exitEmitted
        LogLevel.DEBUG | LogLevel.DEBUG | [new FieldExtractorRef("traceId", "com/example/Foo", "getTrace", "()Ljava/lang/String;", false)] || true          | true         | true
        LogLevel.DEBUG | LogLevel.DEBUG | []                                                                                               || false         | true         | true
        LogLevel.OFF   | LogLevel.DEBUG | []                                                                                               || false         | false        | true
        LogLevel.DEBUG | LogLevel.OFF   | []                                                                                               || false         | true         | false
        LogLevel.OFF   | LogLevel.OFF   | []                                                                                               || false         | false        | false
        LogLevel.OFF   | LogLevel.INFO  | []                                                                                               || false         | false        | true
        LogLevel.INFO  | LogLevel.OFF   | []                                                                                               || false         | true         | false
    }

    def "visitEnd emits overload-suffixed synthetic methods when the method name has multiple eligible overloads"() {
        given:
        def methodNodeVoid = realMethodNode("doWork", "()V")
        def methodNodeInt = realMethodNode("doWork", "()I")
        def graph = realGraph([methodNodeVoid, methodNodeInt])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def recordingVisitor = recordingClassVisitor(recordedNames)
        def methodDescVoid = nonBridgeMethodDescStub("doWork", "()V", void.class)
        def methodDescInt = nonBridgeMethodDescStub("doWork", "()I", int.class)
        def methods = Stub(MethodList) { iterator() >> { [methodDescVoid, methodDescInt].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, recordingVisitor, methods)

        when:
        classVisitor.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, INTERNAL_NAME, null, "java/lang/Object", null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()I", null, null)
        classVisitor.visitEnd()

        then:
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "doWork\$void\$void")
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "doWork\$void\$int")
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "doWork\$void\$void")
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "doWork\$void\$int")
        !recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "doWork")
        !recordedNames.contains(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "doWork")
    }

    def "visitEnd emits enrich method even when no synthetic enter or exit requests were collected"() {
        given:
        def extractor = new FieldExtractorRef("traceId", "com/example/Foo", "getTrace", "()Ljava/lang/String;", false)
        def ineligibleMethodNode = realMethodNode("doWork", "()V", false)
        def graph = realGraph([ineligibleMethodNode], LogLevel.DEBUG, LogLevel.DEBUG, [extractor])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def recordingVisitor = recordingClassVisitor(recordedNames)
        def methodDescStub = nonBridgeMethodDescStub("doWork", "()V")
        def methods = Stub(MethodList) { iterator() >> { [methodDescStub].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, recordingVisitor, methods)

        when:
        classVisitor.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, INTERNAL_NAME, null, "java/lang/Object", null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)
        classVisitor.visitEnd()

        then:
        recordedNames.contains(WeavingInternalNames.SYNTHETIC_ENRICH_METHOD)
        !recordedNames.any { it.startsWith(WeavingInternalNames.SYNTHETIC_ENTER_PREFIX) }
        !recordedNames.any { it.startsWith(WeavingInternalNames.SYNTHETIC_EXIT_PREFIX) }
    }

    def "visitMethod ignores a pre-existing synthetic enrich method and visitEnd still emits exactly one enrich method"() {
        given:
        def extractor = new FieldExtractorRef("traceId", "com/example/Foo", "getTrace", "()Ljava/lang/String;", false)
        def graph = realGraph([realMethodNode("doWork", "()V")], LogLevel.DEBUG, LogLevel.DEBUG, [extractor])
        def transformer = new AotMethodLoggingTransformer(graph, new WeaveRegistration(ClassFile.of()))
        def recordedNames = []
        def recordingVisitor = recordingClassVisitor(recordedNames)
        def normalMethodDesc = nonBridgeMethodDescStub("doWork", "()V")
        def methods = Stub(MethodList) { iterator() >> { [normalMethodDesc].iterator() } }
        def classVisitor = wrapWithoutBuildContext(transformer, recordingVisitor, methods)

        when:
        classVisitor.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, INTERNAL_NAME, null, "java/lang/Object", null)
        classVisitor.visitMethod(Opcodes.ACC_PUBLIC, "doWork", "()V", null, null)
        def revisited = classVisitor.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                WeavingInternalNames.SYNTHETIC_ENRICH_METHOD,
                "(Lnet/bytebuddy/asm/Advice\$This;)V", null, null)
        classVisitor.visitEnd()

        then:
        revisited == null
        recordedNames.count(WeavingInternalNames.SYNTHETIC_ENRICH_METHOD) == 1
    }

    private RegistryRouteGraph routeGraphEmpty() {
        realGraph([])
    }

    private RegistryRouteGraph realGraph(List<MethodNode> methodNodes) {
        realGraph(methodNodes, LogLevel.DEBUG, LogLevel.DEBUG, [])
    }

    private RegistryRouteGraph realGraph(
            List<MethodNode> methodNodes,
            LogLevel enterLevel,
            LogLevel exitLevel,
            List<FieldExtractorRef> extractors) {
        realGraphInternal(methodNodes, enterLevel, exitLevel, extractors, CLASS_NAME)
    }

    private RegistryRouteGraph realGraphWithDeclaringSimpleName(
            List<MethodNode> methodNodes, String declaringSimpleName) {
        realGraphInternal(methodNodes, LogLevel.DEBUG, LogLevel.DEBUG, [], declaringSimpleName)
    }

    private RegistryRouteGraph realGraphInternal(
            List<MethodNode> methodNodes,
            LogLevel enterLevel,
            LogLevel exitLevel,
            List<FieldExtractorRef> extractors,
            String declaringSimpleName) {
        def rule = new MethodLoggingRule(
                "test-route", new ProfileSelectors(["sample"], [], ["App"]), enterLevel, exitLevel, extractors)
        def metadata = new RegistryMetadata("sample.Registry", 16, [])
        def factory = { graph, type ->
            new TypeNode(
                    "sample",
                    declaringSimpleName,
                    false,
                    false,
                    Family.NONE,
                    Optional.of(rule),
                    Optional.empty(),
                    methodNodes,
                    [],
                    [])
        } as RegistryRouteGraph.TypeNodeFactory
        new RegistryRouteGraph(metadata, [rule], [], factory)
    }

    private MethodNode realMethodNode(String name, String descriptor, boolean shapeEligible = true) {
        new MethodNode(
                name,
                descriptor,
                false,
                shapeEligible,
                Family.NONE,
                Family.NONE,
                Collections.emptyList(),
                Family.NONE,
                false)
    }

    private TypeDescription typeDescriptionStub() {
        Stub(TypeDescription) {
            getSimpleName() >> CLASS_NAME
            getName() >> BINARY_NAME
            getInternalName() >> INTERNAL_NAME
        }
    }

    private ClassVisitor wrapWithoutBuildContext(
            AotMethodLoggingTransformer transformer, ClassVisitor classVisitor, MethodList methods,
            TypeDescription typeDescription = typeDescriptionStub()) {
        Implementation.Context ignoredImplementationContext = null
        TypePool ignoredTypePool = null
        FieldList ignoredFields = null
        int writerFlags = 0
        int readerFlags = 0
        transformer.wrap(
                typeDescription,
                classVisitor,
                ignoredImplementationContext,
                ignoredTypePool,
                ignoredFields,
                methods,
                writerFlags,
                readerFlags)
    }

    private MethodList emptyMethodList() {
        Stub(MethodList) { iterator() >> [].iterator() }
    }

    private MethodDescription nonBridgeMethodDescStub(String name, String descriptor, Class<?> returnType = void.class) {
        def returnTypeDesc = TypeDescription.ForLoadedType.of(returnType)
        def declaringType = typeDescriptionStub()
        Stub(MethodDescription) {
            isBridge() >> false
            getInternalName() >> name
            getName() >> name
            getDescriptor() >> descriptor
            isStatic() >> false
            getModifiers() >> Opcodes.ACC_PUBLIC
            getParameters() >> new ParameterList.Empty<>()
            getDeclaredAnnotations() >> Stub(AnnotationList) {
                isAnnotationPresent(_) >> false
                ofType(_) >> null
                iterator() >> [].iterator()
            }
            getDeclaringType() >> Stub(TypeDescription.Generic) {
                asErasure() >> declaringType
                getInterfaces() >> Stub(TypeList.Generic) { iterator() >> [].iterator() }
            }
            getReturnType() >> Stub(TypeDescription.Generic) {
                asErasure() >> returnTypeDesc
            }
            asSignatureToken() >> new MethodDescription.SignatureToken(
                    name, returnTypeDesc, Collections.emptyList())
        }
    }

    private List sentinelAndDelegate() {
        def sentinel = new MethodVisitor(Opcodes.ASM9) {}
        def wrappedClassVisitor = new ClassVisitor(Opcodes.ASM9) {
            @Override
            MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                sentinel
            }
        }
        [sentinel, wrappedClassVisitor]
    }

    private ClassVisitor recordingClassVisitor(List<String> recordedNames, List<String> recordedBodies = []) {
        new ClassVisitor(Opcodes.ASM9) {
            @Override
            MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                recordedNames << name
                new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    void visitCode() { recordedBodies << name }
                }
            }
        }
    }
}
