package org.libprunus.spring.error

import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.ExceptionTranslationFilter
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import spock.lang.Specification

class SecurityHandOffAutoConfigurationIntegrationSpec extends Specification {

    private final WebApplicationContextRunner servletRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SecurityHandOffAutoConfiguration))

    def "registers SecurityHandOffAdvice in a servlet web application"() {
        given:
        int count = 0

        when:
        servletRunner.run { context -> count = context.getBeansOfType(SecurityHandOffAdvice).size() }

        then:
        count == 1
    }

    def "backs off when the application already defines a SecurityHandOffAdvice bean"() {
        given:
        def custom = new SecurityHandOffAdvice()
        SecurityHandOffAdvice resolved = null
        int count = 0

        when:
        servletRunner.withBean(SecurityHandOffAdvice, { custom }).run { context ->
            resolved = context.getBean(SecurityHandOffAdvice)
            count = context.getBeansOfType(SecurityHandOffAdvice).size()
        }

        then:
        resolved.is(custom)

        and: "the auto-configured advice was suppressed, not added alongside"
        count == 1
    }

    def "does not register the advice when a piece of Spring Security is missing from the classpath"() {
        given:
        boolean present = true

        when:
        servletRunner.withClassLoader(new FilteredClassLoader(hidden))
                .run { context -> present = !context.getBeansOfType(SecurityHandOffAdvice).isEmpty() }

        then:
        !present

        where:
        // Without the filter there is nothing downstream to hand an exception back to, and without
        // Spring MVC there is no catch-all to beat - either way the advice has to stand down.
        hidden << [AccessDeniedException, ExceptionTranslationFilter, ResponseEntityExceptionHandler]
    }

    def "does not register the advice outside a servlet web application"() {
        given:
        boolean present = true

        when:
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SecurityHandOffAutoConfiguration))
                .run { context -> present = !context.getBeansOfType(SecurityHandOffAdvice).isEmpty() }

        then:
        !present
    }
}
