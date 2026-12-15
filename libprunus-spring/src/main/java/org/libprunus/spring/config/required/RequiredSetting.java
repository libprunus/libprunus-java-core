package org.libprunus.spring.config.required;

public interface RequiredSetting {
    enum Source {
        CONFIGURATION_PROPERTY,
        ENVIRONMENT_VARIABLE
    }

    Source source();

    String settingName();

    String purpose();

    String howToFill();
}
