package org.libprunus.spring.config.json;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/**
 * The default customizer installs a validator that preserves Jackson's base-type restrictions.
 * It allows class-name subtypes only in {@code libprunus.json.allowed-packages}, which defaults to an empty list.
 */
@AutoConfiguration
@ConditionalOnClass({JsonMapper.class, JsonMapperBuilderCustomizer.class})
@EnableConfigurationProperties(SafeJacksonProperties.class)
public class SafeJacksonAutoConfiguration {
    public SafeJacksonAutoConfiguration() {}

    @Bean
    @ConditionalOnMissingBean(name = "libprunusPolymorphicTypeValidatorCustomizer")
    public JsonMapperBuilderCustomizer libprunusPolymorphicTypeValidatorCustomizer(SafeJacksonProperties properties) {
        var validator = new BaseTypeLimitingPackageValidator(properties.allowedPackages());
        return builder -> builder.polymorphicTypeValidator(validator);
    }
}
