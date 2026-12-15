package org.libprunus.spring.config.required.fixture

import org.springframework.core.env.Environment

final class FixtureFeature {
    static final String ENABLED_PROPERTY = "fixture.feature.enabled"
    static final String DESTINATION_PROPERTY = "fixture.feature.destination"
    static final String DEFAULT_DESTINATION = "default-destination"

    private FixtureFeature() {
    }

    static boolean active(Environment environment) {
        environment.getProperty(ENABLED_PROPERTY, Boolean, false)
    }
}
