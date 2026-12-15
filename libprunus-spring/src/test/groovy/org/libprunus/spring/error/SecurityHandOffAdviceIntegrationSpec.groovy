package org.libprunus.spring.error

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

import jakarta.servlet.ServletException
import org.libprunus.spring.error.fixture.MethodSecurityTestApp
import org.spockframework.spring.EnableSharedInjection
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.RememberMeAuthenticationToken
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.security.core.authority.AuthorityUtils
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import spock.lang.Shared
import spock.lang.Specification

@SpringBootTest(classes = MethodSecurityTestApp)
@EnableSharedInjection
class SecurityHandOffAdviceIntegrationSpec extends Specification {

    @Shared
    @Autowired
    WebApplicationContext context

    @Shared private MockMvc mockMvc

    def setupSpec() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
    }

    @WithMockUser(roles = "USER")
    def "a denial by a fully authenticated caller is left to the chain's AccessDeniedHandler"() {
        when:
        def response = mockMvc.perform(get("/admin-only")).andReturn().response

        then: "the handler committed a bare 403; its body materialises on /error, which MockMvc never dispatches"
        response.status == 403
        response.contentAsString.isEmpty()
        response.getHeader(HttpHeaders.WWW_AUTHENTICATE) == null
    }

    @WithMockUser(roles = "USER")
    def "a denial on a chain carrying its own accessDeniedHandler is answered by that handler"() {
        when:
        def response = mockMvc.perform(get("/custom-denied/admin-only")).andReturn().response

        then:
        response.status == 403
        response.getHeader(MethodSecurityTestApp.DENIED_BY_HEADER) == "application"
        response.contentAsString.isEmpty()
    }

    @WithMockUser(roles = "USER")
    def "an AccessDeniedException thrown by application code is handed off the same way"() {
        when:
        def response = mockMvc.perform(get("/denied-by-hand")).andReturn().response

        then: "the chain answered it exactly as it answers a @PreAuthorize denial"
        response.status == 403
        response.contentAsString.isEmpty()
        response.getHeader(HttpHeaders.WWW_AUTHENTICATE) == null
    }

    def "a denial the filter must challenge reaches the entry point"() {
        when:
        def response = mockMvc.perform(get("/admin-only").with(authentication(caller))).andReturn().response

        then:
        response.status == 401
        response.getHeader(HttpHeaders.WWW_AUTHENTICATE)?.startsWith("Basic realm=")
        response.contentAsString.isEmpty()

        where:
        caller << [
                new AnonymousAuthenticationToken("key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")),
                new RememberMeAuthenticationToken("key", "user", AuthorityUtils.createAuthorityList("ROLE_USER"))
        ]
    }

    def "a @PreAuthorize call with anonymous authentication disabled reaches the entry point too"() {
        when:
        def response = mockMvc.perform(get("/no-anonymous/admin-only")).andReturn().response

        then:
        response.status == 401
        response.getHeader(HttpHeaders.WWW_AUTHENTICATE)?.startsWith("Basic realm=")
        response.contentAsString.isEmpty()
    }

    @WithMockUser(roles = "USER")
    def "with no ExceptionTranslationFilter wrapping the dispatcher the denial escapes, as documented"() {
        given:
        def withoutSecurity = MockMvcBuilders.webAppContextSetup(context).build()

        when:
        withoutSecurity.perform(get("/admin-only"))

        then: "nothing catches it: FrameworkServlet wraps it and the container, not SecurityHandOffAdvice, answers"
        def failure = thrown(ServletException)
        failure.cause instanceof AuthorizationDeniedException
    }
}
