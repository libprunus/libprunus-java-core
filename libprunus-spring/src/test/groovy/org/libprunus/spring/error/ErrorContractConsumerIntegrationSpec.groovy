package org.libprunus.spring.error

import jakarta.servlet.http.HttpServletResponse
import org.libprunus.core.error.ApiErrorException
import org.libprunus.core.error.ErrorCategory
import org.libprunus.core.error.ErrorCode
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import spock.lang.Specification

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = TestApp)
class ErrorContractConsumerIntegrationSpec extends Specification {

    @Value('${local.server.port}')
    int port

    private static final String USERNAME = "user"

    private static final String PASSWORD = "secret"

    private final RestClient client = RestClient.create()

    def "a client deserializes a successful response into the domain type, not a ProblemDetail"() {
        when:
        def order = client.get().uri("http://localhost:${port}/orders/42").accept(MediaType.APPLICATION_JSON).retrieve().body(OrderDto)

        then:
        order.id() == "42"
        order.status() == "OPEN"
    }

    def "a client reads status and code uniformly across every error level"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            client.get().uri("http://localhost:${port}${path}").accept(MediaType.APPLICATION_JSON).retrieve().body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.statusCode.value() == status
        failure.getResponseBodyAs(ProblemDetail).properties.get("code") == code

        where:
        path               || status | code
        "/order"           || 404    | "ORDER_NOT_FOUND"
        "/conflict"        || 409    | "DUPLICATE_ORDER"
        "/only-post"       || 405    | "METHOD_NOT_ALLOWED"
        "/admin"           || 403    | "FORBIDDEN"
        "/secure/admin"    || 401    | "UNAUTHORIZED"
        "/bad-credentials" || 500    | "INTERNAL"
        "/unexpected"      || 500    | "INTERNAL"
        "/boom"            || 500    | "INTERNAL_SERVER_ERROR"
    }

    def "a security denial is answered by the filter chain, so it lands on /error in Boot's error shape"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            client.get().uri("http://localhost:${port}/secure/admin")
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + "${USERNAME}:${PASSWORD}".bytes.encodeBase64().toString())
                    .accept(MediaType.APPLICATION_JSON).retrieve().body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.statusCode.value() == 403
        failure.getResponseBodyAs(ProblemDetail).properties.get("code") == "FORBIDDEN"

        and: "Boot's /error attributes, not the outlet's ProblemDetail — this is what the hand-off changed"
        failure.responseHeaders.contentType.isCompatibleWith(MediaType.APPLICATION_JSON)
        failure.responseBodyAsString.contains('"path":"/secure/admin"')
        !failure.responseBodyAsString.contains('"title"')
    }

    def "the code round-trips back to the shared ErrorCode enum, type-safely"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            client.get().uri("http://localhost:${port}/order").accept(MediaType.APPLICATION_JSON).retrieve().body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.getResponseBodyAs(ProblemDetail).properties.get("code") == OrderError.ORDER_NOT_FOUND.code()
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity
    @Import(OrderController)
    static class TestApp {
        @Bean
        @Order(1)
        SecurityFilterChain basicAuthenticated(HttpSecurity http) {
            http.securityMatcher("/secure/**")
                    .authorizeHttpRequests { it.anyRequest().permitAll() }
                    .httpBasic(Customizer.withDefaults())
                    .build()
        }

        @Bean
        @Order(2)
        SecurityFilterChain permitAll(HttpSecurity http) {
            http.authorizeHttpRequests { it.anyRequest().permitAll() }.build()
        }

        @Bean
        UserDetailsService users() {
            new InMemoryUserDetailsManager(
                    User.withUsername(USERNAME).password("{noop}" + PASSWORD).roles("USER").build())
        }
    }

    @RestController
    static class OrderController {
        @GetMapping("/orders/42")
        OrderDto found() {
            new OrderDto("42", "OPEN")
        }

        @GetMapping("/order")
        String order() {
            throw new ApiErrorException(OrderError.ORDER_NOT_FOUND, "Order 42 not found")
        }

        @GetMapping("/conflict")
        String conflict() {
            throw new ApiErrorException(OrderError.DUPLICATE_ORDER, "Order already exists")
        }

        @PostMapping("/only-post")
        String onlyPost() {
            "created"
        }

        @GetMapping("/admin")
        @PreAuthorize("hasRole('ADMIN')")
        String admin() {
            "secret"
        }

        @GetMapping("/secure/admin")
        @PreAuthorize("hasRole('ADMIN')")
        String secureAdmin() {
            "secret"
        }

        @GetMapping("/bad-credentials")
        String badCredentials() {
            throw new BadCredentialsException("Bad credentials")
        }

        @GetMapping("/unexpected")
        String unexpected() {
            throw new IllegalStateException("internal boom")
        }

        @GetMapping("/boom")
        void boom(HttpServletResponse response) {
            response.sendError(500)
        }
    }

    record OrderDto(String id, String status) {}

    enum OrderError implements ErrorCode {
        ORDER_NOT_FOUND(ErrorCategory.NOT_FOUND),
        DUPLICATE_ORDER(ErrorCategory.CONFLICT)

        private final ErrorCategory category

        OrderError(ErrorCategory category) {
            this.category = category
        }

        @Override
        String code() {
            name()
        }

        @Override
        ErrorCategory category() {
            this.category
        }
    }
}
