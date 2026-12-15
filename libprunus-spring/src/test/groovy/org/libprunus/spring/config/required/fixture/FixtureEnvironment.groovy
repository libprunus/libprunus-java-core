package org.libprunus.spring.config.required.fixture

import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.core.env.AbstractEnvironment
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.MutablePropertySources
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.env.SystemEnvironmentPropertySource

final class FixtureEnvironment extends AbstractEnvironment {
    private final Map<String, String> processVariables

    FixtureEnvironment(Map<String, Object> properties, Map<String, String> processVariables) {
        super(sourcesOf(properties, processVariables))
        this.processVariables = processVariables
        ConfigurationPropertySources.attach(this)
    }

    private static MutablePropertySources sourcesOf(Map<String, Object> properties, Map<String, String> processVariables) {
        def sources = new MutablePropertySources()
        sources.addLast(new MapPropertySource("properties", properties))
        sources.addLast(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, new LinkedHashMap<String, Object>(processVariables)))
        sources
    }

    @Override
    Map<String, Object> getSystemEnvironment() {
        new LinkedHashMap<String, Object>(processVariables)
    }
}
