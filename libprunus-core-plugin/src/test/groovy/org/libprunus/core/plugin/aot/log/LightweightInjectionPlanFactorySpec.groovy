package org.libprunus.core.plugin.aot.log

import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.jar.asm.Type
import net.bytebuddy.matcher.ElementMatchers
import org.libprunus.core.log.runtime.LogLevel
import spock.lang.Specification

class LightweightInjectionPlanFactorySpec extends Specification {

    private static final TypeDescription FIXTURE_TYPE = TypeDescription.ForLoadedType.of(Fixture)

    private static MethodDescription fixtureMethod(String name) {
        FIXTURE_TYPE.getDeclaredMethods()
                .filter(ElementMatchers.named(name))
                .getOnly()
    }

    static class Fixture {
        void voidNoArgs() {}
        int intReturn(int x) { return x }
        long wideReturn(double d) { return 0L }
        String referenceReturn() { "" }
        static int staticNoArgs() { 0 }
        void mixedWide(long a, int b, double c, String d) {}
        static void staticWideOnly(long a, double b) {}
    }

    def "plan builds syntheticEnterName by prefixing methodName with the enter prefix and appending the overload suffix"() {
        given:
        def method = fixtureMethod(methodName)

        when:
        def plan = LightweightInjectionPlanFactory.plan(method, overloadSuffix, false)

        then:
        plan.syntheticEnterName() == expected

        where:
        methodName   | overloadSuffix || expected
        "voidNoArgs" | ""             || WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "voidNoArgs"
        "voidNoArgs" | "\$1"          || WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "voidNoArgs" + "\$1"
        "intReturn"  | "\$xyz"        || WeavingInternalNames.SYNTHETIC_ENTER_PREFIX + "intReturn" + "\$xyz"
    }

    def "plan builds syntheticExitName by prefixing methodName with the exit prefix and appending the overload suffix"() {
        given:
        def method = fixtureMethod(methodName)

        when:
        def plan = LightweightInjectionPlanFactory.plan(method, overloadSuffix, false)

        then:
        plan.syntheticExitName() == expected

        where:
        methodName   | overloadSuffix || expected
        "voidNoArgs" | ""             || WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "voidNoArgs"
        "voidNoArgs" | "\$1"          || WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "voidNoArgs" + "\$1"
        "intReturn"  | "\$xyz"        || WeavingInternalNames.SYNTHETIC_EXIT_PREFIX + "intReturn" + "\$xyz"
    }

    def "plan delegates syntheticEnterDescriptor to SyntheticMethodEmitter.buildSyntheticEnterDescriptor"() {
        given:
        def method = fixtureMethod(methodName)

        when:
        def plan = LightweightInjectionPlanFactory.plan(method, "", false)

        then:
        plan.syntheticEnterDescriptor() == SyntheticMethodEmitter.buildSyntheticEnterDescriptor(method)

        where:
        methodName << ["voidNoArgs", "intReturn", "wideReturn", "mixedWide", "staticNoArgs"]
    }

    def "plan passes returnType to syntheticExitDescriptor when returnSuppressed is false and VOID when returnSuppressed is true"() {
        given:
        def method = fixtureMethod(methodName)
        def expectedExitReturn = returnSuppressed ? Type.VOID_TYPE : Type.getReturnType(method.getDescriptor())

        when:
        def plan = LightweightInjectionPlanFactory.plan(method, "", returnSuppressed)

        then:
        plan.syntheticExitDescriptor() == SyntheticMethodEmitter.buildSyntheticExitDescriptor(expectedExitReturn)

        where:
        methodName   | returnSuppressed
        "voidNoArgs" | false
        "voidNoArgs" | true
        "intReturn"  | false
        "intReturn"  | true
        "wideReturn" | false
        "wideReturn" | true
    }

    def "LogLevel.isEnabledMethodName returns the correct check method name for each active level"() {
        expect:
        level.isEnabledMethodName() == expected

        where:
        level            || expected
        LogLevel.TRACE   || "isTraceEnabled"
        LogLevel.DEBUG   || "isDebugEnabled"
        LogLevel.INFO    || "isInfoEnabled"
        LogLevel.WARN    || "isWarnEnabled"
        LogLevel.ERROR   || "isErrorEnabled"
    }

    def "LogLevel.isEnabledMethodName throws IllegalStateException carrying level-check guard message for OFF"() {
        when:
        LogLevel.OFF.isEnabledMethodName()

        then:
        def ex = thrown(IllegalStateException)
        ex.message == "OFF level should be skipped before level check"
    }

    def "LogLevel.fluentMethodName returns the correct fluent builder method name for each active level"() {
        expect:
        level.fluentMethodName() == expected

        where:
        level            || expected
        LogLevel.TRACE   || "atTrace"
        LogLevel.DEBUG   || "atDebug"
        LogLevel.INFO    || "atInfo"
        LogLevel.WARN    || "atWarn"
        LogLevel.ERROR   || "atError"
    }

    def "LogLevel.fluentMethodName throws IllegalStateException carrying fluent-invocation guard message for OFF"() {
        when:
        LogLevel.OFF.fluentMethodName()

        then:
        def ex = thrown(IllegalStateException)
        ex.message == "OFF level should be skipped before fluent invocation"
    }
}
