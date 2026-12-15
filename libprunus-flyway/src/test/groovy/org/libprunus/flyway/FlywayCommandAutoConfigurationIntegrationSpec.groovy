package org.libprunus.flyway

import org.flywaydb.core.Flyway
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.context.annotation.ImportCandidates
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.NestedExceptionUtils
import spock.lang.Specification

class FlywayCommandAutoConfigurationIntegrationSpec extends Specification {

    private static final ApplicationContextRunner RUNNER = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FlywayCommandAutoConfiguration))

    def "is registered as an auto-configuration, so a consumer imports nothing"() {
        expect:
        ImportCandidates.load(AutoConfiguration, null).toList()
                .contains('org.libprunus.flyway.FlywayCommandAutoConfiguration')
    }

    def "backs off when Flyway is absent from the classpath"() {
        given:
        Throwable failure = null
        String[] registered = null

        when:
        RUNNER.withClassLoader(new FilteredClassLoader(Flyway))
                .run { context ->
                    failure = context.startupFailure
                    registered = context.getBeanNamesForType(FlywayMigrationStrategy)
                }

        then:
        failure == null
        registered.length == 0
    }

    def "switches off when Flyway is explicitly disabled"() {
        given:
        Throwable failure = null
        String[] registered = null

        when:
        RUNNER.withPropertyValues('spring.flyway.enabled=false')
                .run { context ->
                    failure = context.startupFailure
                    registered = context.getBeanNamesForType(FlywayMigrationStrategy)
                }

        then:
        failure == null
        registered.length == 0
    }

    def "binds '#rawValue' to #expected, so spelling need not match the constant"() {
        given:
        FlywayCommand bound = null

        when:
        RUNNER.withPropertyValues("prunus.flyway.command=$rawValue")
                .run { context -> bound = context.getBean(FlywayCommandAutoConfiguration.CommandProperties).command() }

        then:
        bound == expected

        where:
        rawValue   || expected
        'migrate'  || FlywayCommand.MIGRATE
        'BASELINE' || FlywayCommand.BASELINE
        'validate' || FlywayCommand.VALIDATE
    }

    def "refuses to start on '#rawValue', which names no command"() {
        given:
        Throwable failure = null

        when:
        RUNNER.withPropertyValues("prunus.flyway.command=$rawValue")
                .run { context -> failure = context.startupFailure }

        then:
        NestedExceptionUtils.getMostSpecificCause(failure) instanceof IllegalArgumentException

        where:
        rawValue << ['clean', 'bogus']
    }

    def "refuses to start when the command property is #description"() {
        given:
        Throwable failure = null

        when:
        RUNNER.withPropertyValues(propertyValues as String[])
                .run { context -> failure = context.startupFailure }

        then:
        def cause = NestedExceptionUtils.getMostSpecificCause(failure)
        cause instanceof IllegalStateException
        cause.message == 'prunus.flyway.command is required (env PRUNUS_FLYWAY_COMMAND)'

        where:
        description || propertyValues
        'absent'    || []
        'empty'     || ['prunus.flyway.command=']
    }

    def "backs off to an application strategy and then demands no command property"() {
        given:
        def custom = { Flyway flyway -> } as FlywayMigrationStrategy
        Throwable failure = null
        String[] registered = null
        FlywayMigrationStrategy resolved = null

        when:
        RUNNER.withBean('customStrategy', FlywayMigrationStrategy, { custom })
                .run { context ->
                    failure = context.startupFailure
                    if (failure == null) {
                        registered = context.getBeanNamesForType(FlywayMigrationStrategy)
                        resolved = context.getBean(FlywayMigrationStrategy)
                    }
                }

        then:
        failure == null
        registered.toList() == ['customStrategy']
        resolved.is(custom)
    }
}
