package org.libprunus.spring.error;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Registers {@link SecurityHandOffAdvice} for servlet web apps that have Spring Security;
 * a downstream bean replaces it. Handing an exception back only works because
 * {@code ExceptionTranslationFilter} wraps the dispatcher, so spring-security-web has to be there too,
 * and there is nothing to get ahead of without Spring MVC.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(
        value = {AccessDeniedException.class, ResponseEntityExceptionHandler.class},
        name = "org.springframework.security.web.access.ExceptionTranslationFilter")
public class SecurityHandOffAutoConfiguration {
    public SecurityHandOffAutoConfiguration() {}

    @Bean
    @ConditionalOnMissingBean
    public SecurityHandOffAdvice securityHandOffAdvice() {
        return new SecurityHandOffAdvice();
    }
}
