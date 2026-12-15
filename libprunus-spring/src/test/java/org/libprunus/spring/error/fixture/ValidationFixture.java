package org.libprunus.spring.error.fixture;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Java fixture whose controller carries method-level constraint annotations so that Spring MVC
 * raises a real {@code HandlerMethodValidationException}. It lives in Java (not the Groovy spec)
 * because Spring 7 resolves argument names solely from {@code -parameters} reflection metadata,
 * which only {@code JavaCompile} emits - a Groovy controller would surface null argument names.
 */
public final class ValidationFixture {

    private ValidationFixture() {}

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(Controller.class)
    public static class App {

        @Bean
        SecurityFilterChain permitAll(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .csrf(csrf -> csrf.disable())
                    .build();
        }
    }

    @RestController
    public static class Controller {

        @PostMapping("/validate/body")
        String body(@Valid @RequestBody Form form) {
            return "ok";
        }

        @GetMapping("/validate/param")
        String param(@RequestParam("q") @Size(max = 3) String query) {
            return "ok";
        }

        @GetMapping("/validate/path/{id}")
        String path(@PathVariable @Size(max = 3) String id) {
            return "ok";
        }

        @GetMapping("/validate/named-path/{seg}")
        String namedPath(@PathVariable("seg") @Size(max = 3) String segment) {
            return "ok";
        }

        @GetMapping("/validate/header")
        String header(@RequestHeader("X-Tenant") @Size(max = 3) String tenant) {
            return "ok";
        }

        // A direct @Min constraint flips the whole method to method-level validation, so the @Valid
        // command object's nested violation arrives as a ParameterErrors alongside the scalar one.
        @GetMapping("/validate/mixed")
        String mixed(@RequestParam @Min(1) int page, @Valid Form pojo) {
            return "ok";
        }

        @PostMapping("/validate/attributes")
        String attributes(@Valid @RequestBody Attributes attributes) {
            return "ok";
        }
    }

    public record Form(
            @Size(max = 3, message = "name must be 3 characters or fewer")
            String name) {}

    // The constraint sits on the map's value type, so the violation path carries the runtime key rather
    // than a compile-time property name - the only way a JSON Pointer reserved character reaches it.
    public record Attributes(
            Map<String, @Size(max = 3, message = "value must be 3 characters or fewer") String> attrs) {}
}
