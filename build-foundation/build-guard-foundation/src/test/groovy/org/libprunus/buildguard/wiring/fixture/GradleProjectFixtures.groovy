package org.libprunus.buildguard.wiring.fixture

final class GradleProjectFixtures {

    static Map load() {
        def type = GradleProjectFixtures
        def script = type.getResource('GradleProject.groovy')
        new GroovyShell(type.classLoader).evaluate(script.text) as Map
    }
}
