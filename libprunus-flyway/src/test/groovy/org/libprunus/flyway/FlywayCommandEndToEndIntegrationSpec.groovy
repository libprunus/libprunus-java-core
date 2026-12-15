package org.libprunus.flyway

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import javax.sql.DataSource
import org.flywaydb.core.Flyway
import org.h2.jdbcx.JdbcDataSource
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.NestedExceptionUtils
import spock.lang.Specification

class FlywayCommandEndToEndIntegrationSpec extends Specification {

    def "applies a migration through Boot's own initializer when the command is migrate"() {
        given:
        def dataSource = inMemoryDatabase()
        Throwable failure = null

        when:
        runnerFor(dataSource, 'db/e2e')
                .withPropertyValues('prunus.flyway.command=migrate')
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
        tableNames(dataSource).contains('ORDERS')
        singleValue(dataSource, 'SELECT COUNT(*) FROM "flyway_schema_history"'
                + ' WHERE "version" = \'1\' AND "success" = TRUE') == '1'

        cleanup:
        shutdown(dataSource)
    }

    def "reports the pending migration and leaves the schema untouched when the command is info"() {
        given:
        def appender = new ListAppender<ILoggingEvent>()
        appender.start()
        def logger = (Logger) LoggerFactory.getLogger(CommandMigrationStrategy)
        logger.addAppender(appender)
        def dataSource = inMemoryDatabase()
        Throwable failure = null

        when:
        runnerFor(dataSource, 'db/e2e')
                .withPropertyValues('prunus.flyway.command=info')
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
        appender.list*.formattedMessage == ['1 PENDING create orders']
        !tableNames(dataSource).contains('ORDERS')

        cleanup:
        logger.detachAppender(appender)
        shutdown(dataSource)
    }

    def "validate accepts a migrated database and rejects one with a migration still pending"() {
        given:
        def dataSource = inMemoryDatabase()
        def runner = runnerFor(dataSource, 'db/e2e')
        def validation = runner.withPropertyValues('prunus.flyway.command=validate')
        Throwable beforeMigrating = null
        Throwable migrationFailure = null
        Throwable afterMigrating = null

        when:
        validation.run { context -> beforeMigrating = context.startupFailure }
        runner.withPropertyValues('prunus.flyway.command=migrate')
                .run { context -> migrationFailure = context.startupFailure }
        validation.run { context -> afterMigrating = context.startupFailure }

        then:
        beforeMigrating != null
        migrationFailure == null
        afterMigrating == null

        cleanup:
        shutdown(dataSource)
    }

    def "baseline marks the database without applying the migration"() {
        given:
        def dataSource = inMemoryDatabase()
        Throwable failure = null

        when:
        runnerFor(dataSource, 'db/e2e').withPropertyValues('prunus.flyway.command=baseline')
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
        !tableNames(dataSource).contains('ORDERS')
        singleValue(dataSource, 'SELECT COUNT(*) FROM "flyway_schema_history"'
                + ' WHERE "type" = \'BASELINE\'') == '1'

        cleanup:
        shutdown(dataSource)
    }

    def "does nothing and fails nothing when Flyway is disabled"() {
        given:
        def dataSource = inMemoryDatabase()
        Throwable failure = null

        when:
        runnerFor(dataSource, 'db/e2e').withPropertyValues('spring.flyway.enabled=false')
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
        tableNames(dataSource).isEmpty()

        cleanup:
        shutdown(dataSource)
    }

    def "refuses to start when an application-defined Flyway bean leaves Boot with no initializer"() {
        given:
        def dataSource = inMemoryDatabase()
        Throwable failure = null

        when:
        runnerFor(dataSource, 'db/e2e')
                .withBean(Flyway, { Flyway.configure().dataSource(dataSource).locations('classpath:db/e2e').load() })
                .withPropertyValues('prunus.flyway.command=migrate')
                .run { context -> failure = context.startupFailure }

        then:
        NestedExceptionUtils.getMostSpecificCause(failure).message
                .startsWith('No FlywayMigrationInitializer bean was configured')
        !tableNames(dataSource).contains('ORDERS')

        cleanup:
        shutdown(dataSource)
    }

    def "propagates a failing migration as a startup failure"() {
        given:
        def dataSource = inMemoryDatabase()
        Throwable failure = null

        when:
        runnerFor(dataSource, 'db/e2e-broken')
                .withPropertyValues('prunus.flyway.command=migrate')
                .run { context -> failure = context.startupFailure }

        then:
        failure != null
        causeMessages(failure).any { it.contains('V1__broken') }
        !tableNames(dataSource).contains('ORDERS')

        cleanup:
        shutdown(dataSource)
    }

    private static ApplicationContextRunner runnerFor(DataSource dataSource, String location) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration,
                        FlywayCommandAutoConfiguration, FlywayMigrationGuardAutoConfiguration))
                .withBean(DataSource, { dataSource })
                .withPropertyValues("spring.flyway.locations=classpath:$location")
    }

    private static DataSource inMemoryDatabase() {
        def dataSource = new JdbcDataSource()
        // DB_CLOSE_DELAY keeps the database alive between the context's connections and the assertions.
        dataSource.setURL("jdbc:h2:mem:${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
        dataSource.user = 'sa'
        dataSource
    }

    private static List<String> tableNames(DataSource dataSource) {
        rows(dataSource, "SELECT table_name FROM information_schema.tables WHERE table_schema = 'PUBLIC'")
    }

    private static String singleValue(DataSource dataSource, String sql) {
        rows(dataSource, sql).first()
    }

    private static List<String> causeMessages(Throwable failure) {
        def messages = []
        for (Throwable current = failure; current != null; current = current.cause) {
            messages << String.valueOf(current.message)
        }
        messages
    }

    private static void shutdown(DataSource dataSource) {
        dataSource.connection.withCloseable { it.createStatement().withCloseable { it.execute('SHUTDOWN') } }
    }

    private static List<String> rows(DataSource dataSource, String sql) {
        dataSource.connection.withCloseable { connection ->
            connection.createStatement().withCloseable { statement ->
                def result = statement.executeQuery(sql)
                def values = []
                while (result.next()) {
                    values << result.getString(1)
                }
                values
            }
        }
    }
}
