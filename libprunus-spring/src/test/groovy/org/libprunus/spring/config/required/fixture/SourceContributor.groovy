package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting
import org.libprunus.spring.config.required.RequiredSettingsContributor
import org.springframework.core.env.Environment

class SourceContributor implements RequiredSettingsContributor {
    static final String PROPERTY_NAME = "relaxed.endpoint"
    static final String RELAXED_VARIABLE_NAME = "RELAXED_ENDPOINT"
    static final String VARIABLE_NAME = "SOURCE_ONLY_KEY"

    @Override
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment) {
        [
                FixtureSetting.property(PROPERTY_NAME, "Endpoint read through configuration.",
                        "Set relaxed.endpoint."),
                FixtureSetting.variable(VARIABLE_NAME, "Key read from the process.",
                        "Inject SOURCE_ONLY_KEY into the application process.")
        ]
    }
}
