package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting
import org.libprunus.spring.config.required.RequiredSettingsContributor
import org.springframework.core.env.Environment

class BetaContributor implements RequiredSettingsContributor {
    @Override
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment) {
        [
                FixtureSetting.property("beta.destination", "Destination for beta deliveries.",
                        "Set beta.destination to the beta destination."),
                FixtureSetting.variable("BETA_REGION", "Authorizes beta deliveries.",
                        "Inject BETA_REGION into the application process.")
        ]
    }
}
