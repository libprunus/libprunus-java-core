package org.libprunus.flyway;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.aot.AbstractAotProcessor;

// Separate from FlywayCommandAutoConfiguration so spring.autoconfigure.exclude can drop the veto
// alone, without also switching Flyway off.
@AutoConfiguration
@ConditionalOnClass(FlywayMigrationInitializer.class)
@ConditionalOnBooleanProperty(name = "spring.flyway.enabled", matchIfMissing = true)
public final class FlywayMigrationGuardAutoConfiguration {
    public FlywayMigrationGuardAutoConfiguration() {}

    // An application-defined Flyway bean suppresses Boot's flywayInitializer, leaving any migration
    // strategy uncalled. Must stay static, or Spring instantiates the whole class too early.
    @Bean
    static BeanFactoryPostProcessor flywayMigrationGuard() {
        return beanFactory -> {
            // refreshForAotProcessing invokes BFPPs too, at build time, where no datasource exists.
            if (Boolean.getBoolean(AbstractAotProcessor.AOT_PROCESSING)) {
                return;
            }
            if (beanFactory.getBeanNamesForType(FlywayMigrationInitializer.class, true, false).length == 0) {
                throw new IllegalStateException("No FlywayMigrationInitializer bean was configured, so no migration"
                        + " would run. Flyway needs a DataSource bean, a JdbcConnectionDetails bean or"
                        + " spring.flyway.url; an application-defined Flyway bean suppresses Boot's initializer."
                        + " Exclude this auto-configuration if that is intended.");
            }
        };
    }
}
