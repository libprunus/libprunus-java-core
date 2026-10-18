package org.libprunus.core.plugin.aot.log

import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.matcher.ElementMatchers
import spock.lang.Specification

class MethodFamilyResolverAlgorithmSpec extends Specification {

    def "analyzeOverrideChain groups sibling overrides before their shared ancestor"() {
        given:
        def method = TypeDescription.ForLoadedType.of(Subject)
                .getDeclaredMethods().filter(ElementMatchers.named("run")).getOnly()

        when:
        def analysis = MethodFamilyResolver.analyzeOverrideChain(method)
        def owners = analysis.layers().collect { layer ->
            layer.collect { it.declaringType.asErasure().name } as Set
        }

        then:
        analysis.isOverride()
        owners == [[Left.name, Right.name] as Set, [Root.name] as Set]
    }

    private interface Root {
        void run()
    }

    private interface Left extends Root {
        void run()
    }

    private interface Right extends Root {
        void run()
    }

    private static class Subject implements Left, Right {
        @Override
        void run() {}
    }
}
