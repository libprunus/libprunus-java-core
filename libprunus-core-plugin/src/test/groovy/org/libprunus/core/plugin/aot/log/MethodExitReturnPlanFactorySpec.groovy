package org.libprunus.core.plugin.aot.log

import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.jar.asm.Type
import net.bytebuddy.matcher.ElementMatchers
import org.libprunus.core.log.runtime.LogLevel
import spock.lang.Specification

class MethodExitReturnPlanFactorySpec extends Specification {

    private static final TypeDescription FIXTURE_TYPE = TypeDescription.ForLoadedType.of(Fixture)

    private static MethodDescription fixtureMethod(String name) {
        FIXTURE_TYPE.getDeclaredMethods()
                .filter(ElementMatchers.named(name))
                .getOnly()
    }

    private static ClassPlanAssembler.MethodPlan methodPlan(MethodDescription method, boolean returnMasked, boolean returnSuppressed = false) {
        def methodKey = new ClassPlanAssembler.MethodKey(
                method.getDeclaringType().asErasure().getInternalName(),
                method.getInternalName(),
                method.getDescriptor())
        int bitsetLength = (method.getParameters().size() + Long.SIZE - 1) >>> 6
        new ClassPlanAssembler.MethodPlan(methodKey, new long[bitsetLength], new long[bitsetLength], returnMasked, returnSuppressed, LogLevel.INFO, LogLevel.INFO)
    }

    def "plan returns plan whose returnType reflects the method descriptor when returnSuppressed is false"() {
        given:
        def method = fixtureMethod(fixtureName)

        when:
        def plan = MethodExitReturnPlanFactory.plan(method, methodPlan(method, false))

        then:
        plan.returnType() == expectedType

        where:
        fixtureName    || expectedType
        "voidReturn"   || Type.VOID_TYPE
        "intReturn"    || Type.INT_TYPE
        "stringReturn" || Type.getType(String)
    }

    def "plan yields non-masked flag when MethodPlan.returnMasked is false"() {
        given:
        def method = fixtureMethod("intReturn")

        when:
        def plan = MethodExitReturnPlanFactory.plan(method, methodPlan(method, false))

        then:
        plan.masked() == false
        plan.returnType() == Type.INT_TYPE
    }

    def "plan propagates masked=true verbatim and leaves returnType unchanged when returnSuppressed is false"() {
        given:
        def method = fixtureMethod("intReturn")

        when:
        def plan = MethodExitReturnPlanFactory.plan(method, methodPlan(method, true))

        then:
        plan.masked() == true
        plan.returnType() == Type.INT_TYPE
    }

    def "plan preserves masked flag verbatim even when descriptor return type is void"() {
        given:
        def method = fixtureMethod("voidReturn")

        when:
        def plan = MethodExitReturnPlanFactory.plan(method, methodPlan(method, true))

        then:
        plan.returnType() == Type.VOID_TYPE
        plan.masked() == true
    }

    def "plan discards returnMasked input when returnSuppressed is true"() {
        given:
        def method = fixtureMethod("stringReturn")

        when:
        def plan = MethodExitReturnPlanFactory.plan(method, methodPlan(method, inputMasked, true))

        then:
        plan.returnType() == Type.VOID_TYPE
        plan.masked() == false

        where:
        inputMasked << [false, true]
    }

    static class Fixture {
        void voidReturn() {}

        int intReturn() { 0 }

        String stringReturn() { null }
    }
}
