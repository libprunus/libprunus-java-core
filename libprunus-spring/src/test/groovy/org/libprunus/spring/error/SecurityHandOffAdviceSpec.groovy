package org.libprunus.spring.error

import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver
import spock.lang.Specification

class SecurityHandOffAdviceSpec extends Specification {

    private final SecurityHandOffAdvice advice = new SecurityHandOffAdvice()

    private final ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(SecurityHandOffAdvice)

    def "the exception caught is rethrown as-is, never wrapped"() {
        given:
        def denial = new AuthorizationDeniedException("Access Denied")

        when:
        advice.handOffToFilterChain(denial)

        then:
        def rethrown = thrown(AuthorizationDeniedException)
        rethrown === denial
    }

    def "the declared mapping covers denials and a missing authentication"() {
        expect:
        resolver.resolveMethod(handled)?.name == "handOffToFilterChain"

        where:
        handled << [
                new AuthorizationDeniedException("Access Denied"),
                new AccessDeniedException("Access Denied"),
                new AuthenticationCredentialsNotFoundException("An Authentication object was not found in the SecurityContext")
        ]
    }

    def "an authentication failure a login endpoint raises stays the application's to answer"() {
        expect:
        resolver.resolveMethod(new BadCredentialsException("Bad credentials")) == null
    }
}
