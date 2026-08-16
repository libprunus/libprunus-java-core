package org.libprunus.spring.error

import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.webmvc.error.DefaultErrorAttributes
import org.springframework.boot.webmvc.error.ErrorAttributes
import spock.lang.Specification

class ErrorAttributesAutoConfigurationIntegrationSpec extends Specification {

    private final WebApplicationContextRunner servletRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ErrorAttributesAutoConfiguration))

    def "registers CodeStampingErrorAttributes as the ErrorAttributes in a servlet web application"() {
        given:
        Class<?> resolvedType = null

        when:
        servletRunner.run { context -> resolvedType = context.getBean(ErrorAttributes).class }

        then:
        resolvedType == CodeStampingErrorAttributes
    }

    def "backs off entirely when the application already defines an ErrorAttributes bean"() {
        given:
        def custom = new CustomErrorAttributes()
        ErrorAttributes resolved = null
        boolean codeStampingPresent = true

        when:
        servletRunner.withBean(ErrorAttributes, { custom }).run { context ->
            resolved = context.getBean(ErrorAttributes)
            codeStampingPresent = !context.getBeansOfType(CodeStampingErrorAttributes).isEmpty()
        }

        then:
        resolved.is(custom)
        !codeStampingPresent
    }

    def "does not register the attributes outside a servlet web application"() {
        given:
        boolean present = true

        when:
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ErrorAttributesAutoConfiguration))
                .run { context -> present = !context.getBeansOfType(CodeStampingErrorAttributes).isEmpty() }

        then:
        !present
    }

    static class CustomErrorAttributes extends DefaultErrorAttributes {}
}
