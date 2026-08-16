package org.libprunus.spring.error

import jakarta.servlet.http.HttpServletResponse
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.error.ErrorAttributes
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import spock.lang.Specification

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = TestApp)
class CodeStampingErrorAttributesIntegrationSpec extends Specification {

    @Autowired
    ApplicationContext context

    @Autowired
    ErrorAttributes errorAttributes

    @Value('${local.server.port}')
    int port

    def "the auto-configured ErrorAttributes replaces Boot's default across the full application context"() {
        expect:
        errorAttributes instanceof CodeStampingErrorAttributes

        and: "Boot's DefaultErrorAttributes was replaced, not merely added alongside"
        context.getBeansOfType(ErrorAttributes).size() == 1
    }

    def "an error committed as a raw status is rendered at /error carrying a stable code, as JSON"() {
        given:
        def request = HttpRequest.newBuilder(URI.create("http://localhost:${port}/boom"))
                .header("Accept", "application/json").GET().build()

        when:
        def response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())

        then:
        response.statusCode() == 500
        response.body().contains('"code":"INTERNAL_SERVER_ERROR"')

        and: "it is the JSON contract, not the Whitelabel HTML page"
        !response.body().contains("<html")
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(BoomController)
    static class TestApp {

        @Bean
        SecurityFilterChain permitAll(HttpSecurity http) {
            http.authorizeHttpRequests { it.anyRequest().permitAll() }.build()
        }
    }

    @RestController
    static class BoomController {
        @GetMapping("/boom")
        void boom(HttpServletResponse response) {
            response.sendError(500)
        }
    }
}
