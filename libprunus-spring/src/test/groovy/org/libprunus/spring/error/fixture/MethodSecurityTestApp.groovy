package org.libprunus.spring.error.fixture

import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler

@SpringBootConfiguration
@EnableAutoConfiguration
@EnableMethodSecurity
@Import(AdminController)
class MethodSecurityTestApp {

    static final String DENIED_BY_HEADER = "X-Denied-By"

    @Bean
    @Order(1)
    SecurityFilterChain withCustomAccessDeniedHandler(HttpSecurity http) {
        AccessDeniedHandler markingHandler = { request, response, denied ->
            response.setHeader(DENIED_BY_HEADER, "application")
            response.sendError(403)
        }
        http.securityMatcher("/custom-denied/**")
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .httpBasic(Customizer.withDefaults())
                .exceptionHandling { it.accessDeniedHandler(markingHandler) }
                .build()
    }

    @Bean
    @Order(2)
    SecurityFilterChain withoutAnonymousAuthentication(HttpSecurity http) {
        http.securityMatcher("/no-anonymous/**")
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .anonymous { it.disable() }
                .httpBasic(Customizer.withDefaults())
                .build()
    }

    @Bean
    @Order(3)
    SecurityFilterChain methodSecurityOnly(HttpSecurity http) {
        http.authorizeHttpRequests { it.anyRequest().permitAll() }
                .httpBasic(Customizer.withDefaults())
                .build()
    }

    // Present only to stop UserDetailsServiceAutoConfiguration logging a generated password per boot.
    @Bean
    UserDetailsService users() {
        new InMemoryUserDetailsManager(User.withUsername("user").password("{noop}secret").roles("USER").build())
    }
}
