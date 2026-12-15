package org.libprunus.core.bytes

import org.libprunus.dependency.test.PackageDependencies
import spock.lang.Specification

class PerformancePackageDependencyIntegrationSpec extends Specification {

    def "compiled measurement packages match the declared dependencies"() {
        when:
        PackageDependencies.check(':libprunus-core')

        then:
        noExceptionThrown()
    }
}
