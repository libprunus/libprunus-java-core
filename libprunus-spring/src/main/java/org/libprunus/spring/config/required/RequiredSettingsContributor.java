package org.libprunus.spring.config.required;

import org.springframework.core.env.Environment;

@FunctionalInterface
public interface RequiredSettingsContributor {
    Iterable<? extends RequiredSetting> requiredSettings(Environment environment);
}
