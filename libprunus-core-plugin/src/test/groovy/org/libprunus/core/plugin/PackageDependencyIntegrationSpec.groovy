package org.libprunus.core.plugin

import org.libprunus.dependency.test.PackageDependencies
import spock.lang.Specification

class PackageDependencyIntegrationSpec extends Specification {

    def "compiled packages match the declared dependencies"() {
        when:
        PackageDependencies.check(':libprunus-core-plugin')

        then:
        noExceptionThrown()
    }
}
