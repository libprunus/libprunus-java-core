package org.libprunus.flyway;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;

final class CommandMigrationStrategy implements FlywayMigrationStrategy {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandMigrationStrategy.class);

    private final FlywayCommand command;

    CommandMigrationStrategy(FlywayCommand command) {
        this.command = command;
    }

    @Override
    public void migrate(Flyway flyway) {
        switch (command) {
            case MIGRATE -> flyway.migrate();
            case VALIDATE -> flyway.validate();
            case INFO -> logInfo(flyway);
            case REPAIR -> flyway.repair();
            case BASELINE -> flyway.baseline();
        }
    }

    private static void logInfo(Flyway flyway) {
        for (MigrationInfo migration : flyway.info().all()) {
            // Version is null for repeatable migrations; slf4j renders that as "null" rather than throwing.
            LOGGER.info("{} {} {}", migration.getVersion(), migration.getState(), migration.getDescription());
        }
    }
}
