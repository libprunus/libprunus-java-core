package org.libprunus.spring.config.required.fixture

import org.libprunus.spring.config.required.RequiredSetting

final class FixtureSetting implements RequiredSetting {
    private final RequiredSetting.Source declaredSource
    private final String declaredName
    private final String declaredPurpose
    private final String declaredHowToFill

    private FixtureSetting(RequiredSetting.Source source, String name, String purpose, String howToFill) {
        declaredSource = source
        declaredName = name
        declaredPurpose = purpose
        declaredHowToFill = howToFill
    }

    static FixtureSetting property(String name, String purpose, String howToFill) {
        new FixtureSetting(RequiredSetting.Source.CONFIGURATION_PROPERTY, name, purpose, howToFill)
    }

    static FixtureSetting variable(String name, String purpose, String howToFill) {
        new FixtureSetting(RequiredSetting.Source.ENVIRONMENT_VARIABLE, name, purpose, howToFill)
    }

    @Override
    RequiredSetting.Source source() {
        declaredSource
    }

    @Override
    String settingName() {
        declaredName
    }

    @Override
    String purpose() {
        declaredPurpose
    }

    @Override
    String howToFill() {
        declaredHowToFill
    }
}
