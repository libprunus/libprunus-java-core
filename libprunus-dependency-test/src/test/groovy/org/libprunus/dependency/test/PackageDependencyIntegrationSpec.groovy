package org.libprunus.dependency.test

import spock.lang.Specification

class PackageDependencyIntegrationSpec extends Specification {

    def "compiled packages match the declared dependencies"() {
        when:
        PackageDependencies.check(':libprunus-dependency-test')

        then:
        noExceptionThrown()
    }
}
