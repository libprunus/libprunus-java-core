package org.libprunus.core.annotation

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target
import spock.lang.Specification

class NotApiSpec extends Specification {
    def 'the artifact boundary marker is retained on types and members in compiled classes'() {
        given:
        def expectedTargets = EnumSet.of(ElementType.TYPE, ElementType.CONSTRUCTOR, ElementType.METHOD, ElementType.FIELD)

        when:
        def retention = NotApi.getAnnotation(Retention).value()
        def targets = NotApi.getAnnotation(Target).value()

        then:
        verifyAll {
            retention == RetentionPolicy.CLASS
            targets.length == expectedTargets.size()
            targets.toList().toSet() == expectedTargets
        }
    }
}
