package org.libprunus.flyway;

import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;

// Mirrors the condition on Boot's own FlywayAutoConfiguration: disabling Flyway must
// switch this off too, or an intentional opt-out becomes a startup failure.
@AutoConfiguration
@ConditionalOnClass({Flyway.class, FlywayMigrationStrategy.class})
@ConditionalOnBooleanProperty(name = "spring.flyway.enabled", matchIfMissing = true)
@EnableConfigurationProperties(FlywayCommandAutoConfiguration.CommandProperties.class)
public final class FlywayCommandAutoConfiguration {

    public FlywayCommandAutoConfiguration() {}

    @ConfigurationProperties(prefix = "prunus.flyway")
    public record CommandProperties(@Nullable FlywayCommand command) {}

    @Bean
    @ConditionalOnMissingBean
    FlywayMigrationStrategy commandMigrationStrategy(CommandProperties properties) {
        // Binding leaves an unset property null. Checking here, not in the record, keeps the demand
        // off a consumer whose own strategy already made this bean back off.
        if (properties.command() == null) {
            throw new IllegalStateException("prunus.flyway.command is required (env PRUNUS_FLYWAY_COMMAND)");
        }
        return strategy(properties.command());
    }

    public static FlywayMigrationStrategy strategy(FlywayCommand command) {
        return new CommandMigrationStrategy(command);
    }
}
