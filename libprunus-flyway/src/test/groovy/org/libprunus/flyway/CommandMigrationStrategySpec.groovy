package org.libprunus.flyway

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationInfo
import org.flywaydb.core.api.MigrationInfoService
import org.flywaydb.core.api.MigrationState
import org.flywaydb.core.api.MigrationVersion
import org.flywaydb.core.api.output.BaselineResult
import org.flywaydb.core.api.output.MigrateResult
import org.flywaydb.core.api.output.RepairResult
import org.slf4j.LoggerFactory
import spock.lang.Specification

class CommandMigrationStrategySpec extends Specification {

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>()
    private final Logger logger = (Logger) LoggerFactory.getLogger(CommandMigrationStrategy)

    def setup() {
        appender.start()
        logger.addAppender(appender)
    }

    def cleanup() {
        logger.detachAppender(appender)
    }

    def "dispatches #command to #operation and invokes no other Flyway operation"() {
        given:
        def flyway = new RecordingFlyway(Stub(MigrationInfoService) { all() >> new MigrationInfo[0] })

        when:
        new CommandMigrationStrategy(command).migrate(flyway)

        then:
        flyway.calls == [operation]

        where:
        // Two zipped pipes rather than a table: a new FlywayCommand constant leaves the right-hand
        // pipe short and Spock fails the run, so no constant can reach production untested.
        command << FlywayCommand.values()
        operation << ['migrate', 'validate', 'info', 'repair', 'baseline']
    }

    def "logs version, state and description at INFO, rendering an absent version as null"() {
        given:
        def versioned = Stub(MigrationInfo) {
            getVersion() >> MigrationVersion.fromVersion('1')
            getState() >> MigrationState.SUCCESS
            getDescription() >> 'create orders'
        }
        def repeatable = Stub(MigrationInfo) {
            getVersion() >> null
            getState() >> MigrationState.PENDING
            getDescription() >> 'refresh views'
        }
        def flyway = new RecordingFlyway(Stub(MigrationInfoService) {
            all() >> ([versioned, repeatable] as MigrationInfo[])
        })

        when:
        new CommandMigrationStrategy(FlywayCommand.INFO).migrate(flyway)

        then:
        appender.list*.formattedMessage == ['1 SUCCESS create orders', 'null PENDING refresh views']
        appender.list*.level == [Level.INFO, Level.INFO]
        flyway.calls == ['info']
    }

    def "logs nothing when no migration is known"() {
        given:
        def flyway = new RecordingFlyway(Stub(MigrationInfoService) { all() >> new MigrationInfo[0] })

        when:
        new CommandMigrationStrategy(FlywayCommand.INFO).migrate(flyway)

        then:
        appender.list.isEmpty()
        flyway.calls == ['info']
    }

    private static class RecordingFlyway extends Flyway {

        final List<String> calls = []
        private final MigrationInfoService infoService

        RecordingFlyway(MigrationInfoService infoService) {
            super(Flyway.configure())
            this.infoService = infoService
        }

        @Override
        MigrateResult migrate() {
            calls << 'migrate'
            null
        }

        @Override
        void validate() {
            calls << 'validate'
        }

        @Override
        MigrationInfoService info() {
            calls << 'info'
            infoService
        }

        @Override
        RepairResult repair() {
            calls << 'repair'
            null
        }

        @Override
        BaselineResult baseline() {
            calls << 'baseline'
            null
        }
    }
}
