package org.libprunus.spring.error;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.context.annotation.Bean;

/**
 * Registers {@link CodeStampingErrorAttributes} ahead of Boot's {@link ErrorMvcAutoConfiguration} so
 * it replaces the default {@link DefaultErrorAttributes}; a downstream {@link ErrorAttributes} bean
 * takes precedence over both.
 */
@AutoConfiguration(before = ErrorMvcAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(DefaultErrorAttributes.class)
public class ErrorAttributesAutoConfiguration {
    public ErrorAttributesAutoConfiguration() {}

    @Bean
    @ConditionalOnMissingBean(ErrorAttributes.class)
    public CodeStampingErrorAttributes codeStampingErrorAttributes() {
        return new CodeStampingErrorAttributes();
    }
}
