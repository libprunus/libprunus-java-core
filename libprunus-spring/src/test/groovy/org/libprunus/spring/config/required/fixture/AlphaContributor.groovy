package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting
import org.libprunus.spring.config.required.RequiredSettingsContributor
import org.springframework.core.env.Environment

class AlphaContributor implements RequiredSettingsContributor {
    @Override
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment) {
        [
                FixtureSetting.property("alpha.endpoint", "Endpoint for alpha deliveries.",
                        "Set alpha.endpoint to the alpha endpoint."),
                FixtureSetting.variable("ALPHA_SIGNING_KEY", "Signs alpha deliveries.",
                        "Inject ALPHA_SIGNING_KEY into the application process.")
        ]
    }
}
