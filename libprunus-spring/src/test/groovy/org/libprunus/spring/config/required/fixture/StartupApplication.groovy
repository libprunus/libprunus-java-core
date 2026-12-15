package org.libprunus.spring.config.required.fixture

import org.springframework.boot.CommandLineRunner
import org.springframework.boot.SpringApplication
import org.springframework.boot.WebApplicationType
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.util.ClassUtils

@Configuration(proxyBeanMethods = false)
class StartupApplication {
    static final String CONSUMER_MARKER = "CONSUMER-CREATED"
    static final String RUNNER_MARKER = "RUNNER-REACHED"

    static void main(String[] args) {
        def application = new SpringApplication(StartupApplication)
        application.webApplicationType = WebApplicationType.NONE
        application.run(args).close()
    }

    @Bean
    String featureConsumer(Environment environment) {
        def destination = environment.getProperty(FixtureFeature.DESTINATION_PROPERTY, FixtureFeature.DEFAULT_DESTINATION)
        println("${CONSUMER_MARKER} destination=${destination}")
        destination
    }

    @Bean
    CommandLineRunner runner(Environment environment) {
        { String[] ignored ->
            def loader = StartupApplication.classLoader
            def securityPresent = ClassUtils.isPresent("org.springframework.security.core.Authentication", loader)
            def validationPresent = ClassUtils.isPresent("jakarta.validation.Validation", loader)
            println("${RUNNER_MARKER} security=${securityPresent} validation=${validationPresent}")
        } as CommandLineRunner
    }
}
