package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting
import org.libprunus.spring.config.required.RequiredSettingsContributor
import org.springframework.core.env.Environment

class FeatureContributor implements RequiredSettingsContributor {
    @Override
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment) {
        if (!FixtureFeature.active(environment)) {
            return []
        }
        [FixtureSetting.property(FixtureFeature.DESTINATION_PROPERTY, "Destination for the optional feature.",
                "Set fixture.feature.destination to the feature destination.")]
    }
}
