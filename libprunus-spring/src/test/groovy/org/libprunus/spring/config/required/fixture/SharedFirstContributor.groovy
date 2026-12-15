package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting
import org.libprunus.spring.config.required.RequiredSettingsContributor
import org.springframework.core.env.Environment

class SharedFirstContributor implements RequiredSettingsContributor {
    @Override
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment) {
        [
                FixtureSetting.property("shared.zone", "Zone shared by two modules.", "Set shared.zone."),
                FixtureSetting.property("shared.region", "Region used by the first module.",
                        "Set shared.region for the first module."),
                FixtureSetting.property("shared.zone", "Zone shared by two modules.", "Set shared.zone.")
        ]
    }
}
