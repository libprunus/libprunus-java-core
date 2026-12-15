package org.libprunus.core.config

import java.util.concurrent.atomic.AtomicReference
import spock.lang.Specification

class CoreRuntimeConfigSpec extends Specification {

    def "Should reject null LogRuntimeConfig at the compact constructor without producing any side effect."() {
        given:
        def producedRef = new AtomicReference<CoreRuntimeConfig>()

        when:
        producedRef.set(new CoreRuntimeConfig(null))

        then:
        def ex = thrown(NullPointerException)
        ex.message == "log must not be null"
        producedRef.get() == null
    }
}
