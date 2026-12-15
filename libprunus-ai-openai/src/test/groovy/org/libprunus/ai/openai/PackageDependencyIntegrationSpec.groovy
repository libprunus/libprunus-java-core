package org.libprunus.ai.openai

import org.libprunus.dependency.test.PackageDependencies
import spock.lang.Specification

class PackageDependencyIntegrationSpec extends Specification {

    def "compiled packages match the declared dependencies"() {
        when:
        PackageDependencies.check(':libprunus-ai-openai')

        then:
        noExceptionThrown()
    }
}
