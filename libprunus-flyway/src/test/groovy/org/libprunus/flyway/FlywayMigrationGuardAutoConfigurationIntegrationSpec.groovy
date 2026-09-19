package org.libprunus.flyway

import org.flywaydb.core.Flyway
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.context.annotation.ImportCandidates
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.aot.AbstractAotProcessor
import org.springframework.core.NestedExceptionUtils
import spock.lang.Specification

class FlywayMigrationGuardAutoConfigurationIntegrationSpec extends Specification {

    private static final FlywayMigrationStrategy NO_OPERATION = { Flyway flyway -> } as FlywayMigrationStrategy

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FlywayMigrationGuardAutoConfiguration))

    def "is registered as an auto-configuration, so a consumer imports nothing"() {
        expect:
        ImportCandidates.load(AutoConfiguration, null).toList()
                .contains('org.libprunus.flyway.FlywayMigrationGuardAutoConfiguration')
    }

    def "backs off when Boot's Flyway module is absent from the classpath"() {
        given:
        Throwable failure = null

        when:
        runner.withClassLoader(new FilteredClassLoader(FlywayMigrationInitializer))
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
    }

    def "switches off when Flyway is explicitly disabled"() {
        given:
        Throwable failure = null

        when:
        runner.withPropertyValues('spring.flyway.enabled=false')
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
    }

    def "fails fast when nothing would run the migration, rather than exiting as a successful no-op"() {
        given:
        Throwable failure = null

        when:
        runner.run { context -> failure = context.startupFailure }

        then:
        def cause = NestedExceptionUtils.getMostSpecificCause(failure)
        cause instanceof IllegalStateException
        cause.message.startsWith('No FlywayMigrationInitializer bean was configured')
    }

    def "stays quiet once an initializer is present"() {
        given:
        Throwable failure = null

        when:
        runner.withBean(FlywayMigrationInitializer, { inertInitializer() })
                .run { context -> failure = context.startupFailure }

        then:
        failure == null
    }

    def "stays silent while Spring AOT processes a context at build time"() {
        given:
        System.setProperty(AbstractAotProcessor.AOT_PROCESSING, 'true')
        Throwable failure = null

        when:
        runner.run { context -> failure = context.startupFailure }

        then:
        failure == null

        cleanup:
        System.clearProperty(AbstractAotProcessor.AOT_PROCESSING)
    }

    def "fails fast even when an application strategy has backed the command module off"() {
        given:
        def custom = { Flyway flyway -> } as FlywayMigrationStrategy
        Throwable failure = null

        when:
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        FlywayCommandAutoConfiguration, FlywayMigrationGuardAutoConfiguration))
                .withBean('customStrategy', FlywayMigrationStrategy, { custom })
                .run { context -> failure = context.startupFailure }

        then:
        NestedExceptionUtils.getMostSpecificCause(failure).message
                .startsWith('No FlywayMigrationInitializer bean was configured')
    }

    def "leaves the command module usable on its own, which is why the two are separate"() {
        given:
        Throwable failure = null
        FlywayMigrationStrategy strategy = null

        when:
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FlywayCommandAutoConfiguration))
                .withPropertyValues('prunus.flyway.command=migrate')
                .run { context ->
                    failure = context.startupFailure
                    if (failure == null) {
                        strategy = context.getBean(FlywayMigrationStrategy)
                    }
                }

        then:
        failure == null
        strategy instanceof CommandMigrationStrategy
    }

    private static FlywayMigrationInitializer inertInitializer() {
        // Real initializer, no-op strategy: afterPropertiesSet must not reach for a database.
        new FlywayMigrationInitializer(new Flyway(Flyway.configure()), NO_OPERATION)
    }
}
