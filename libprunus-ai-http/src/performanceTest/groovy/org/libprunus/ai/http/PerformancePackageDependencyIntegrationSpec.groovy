package org.libprunus.ai.http

import org.libprunus.dependency.test.PackageDependencies
import spock.lang.Specification

class PerformancePackageDependencyIntegrationSpec extends Specification {

    def "compiled measurement packages match the declared dependencies"() {
        when:
        PackageDependencies.check(':libprunus-ai-http')

        then:
        noExceptionThrown()
    }
}
