package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting
import org.libprunus.spring.config.required.RequiredSettingsContributor
import org.springframework.core.env.Environment

class PresenceContributor implements RequiredSettingsContributor {
    static final String PROPERTY_NAME = "presence.value"

    @Override
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment) {
        [FixtureSetting.property(PROPERTY_NAME, "Value whose presence is checked.", "Set presence.value.")]
    }
}
