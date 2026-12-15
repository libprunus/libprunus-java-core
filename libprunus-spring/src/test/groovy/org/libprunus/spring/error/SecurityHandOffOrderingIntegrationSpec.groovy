package org.libprunus.spring.error

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

import org.libprunus.spring.error.fixture.MethodSecurityTestApp
import org.spockframework.spring.EnableSharedInjection
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.WebApplicationContext
import spock.lang.Shared
import spock.lang.Specification

@SpringBootTest(classes = [MethodSecurityTestApp, UnorderedApplicationAdvice, PrioritisedApplicationAdvice])
@EnableSharedInjection
class SecurityHandOffOrderingIntegrationSpec extends Specification {

    @Shared
    @Autowired
    WebApplicationContext context

    @Shared private MockMvc mockMvc

    def setupSpec() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
    }

    def "the library advice pre-empts an application advice that declares no order"() {
        when:
        def response = mockMvc.perform(get("/no-anonymous/admin-only")).andReturn().response

        then:
        response.status == 401
        response.getHeader(HttpHeaders.WWW_AUTHENTICATE)?.startsWith("Basic realm=")

        and: "the application advice never ran, though it also handles AuthenticationCredentialsNotFoundException"
        response.contentAsString.isEmpty()
    }

    @WithMockUser(roles = "USER")
    def "an application advice with an explicit higher-priority order takes the denial back"() {
        when:
        def response = mockMvc.perform(get("/admin-only")).andReturn().response

        then:
        response.status == HttpStatus.I_AM_A_TEAPOT.value()
        response.contentAsString.contains('"handledBy":"application"')
    }

    @RestControllerAdvice
    static class UnorderedApplicationAdvice {
        @ExceptionHandler(AuthenticationCredentialsNotFoundException)
        ProblemDetail handleMissingAuthentication(AuthenticationCredentialsNotFoundException exception) {
            teapot()
        }
    }

    @Order(Ordered.HIGHEST_PRECEDENCE)
    @RestControllerAdvice
    static class PrioritisedApplicationAdvice {
        @ExceptionHandler(AccessDeniedException)
        ProblemDetail handleAccessDenied(AccessDeniedException exception) {
            teapot()
        }
    }

    private static ProblemDetail teapot() {
        def problem = ProblemDetail.forStatus(HttpStatus.I_AM_A_TEAPOT)
        problem.setProperty("handledBy", "application")
        problem
    }
}
