package org.libprunus.spring.config.required;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.event.ApplicationContextInitializedEvent;
import org.springframework.boot.diagnostics.FailureAnalyzedException;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.support.SpringFactoriesLoader;

final class RequiredSettingsReader implements ApplicationListener<ApplicationContextInitializedEvent> {
    @Override
    public void onApplicationEvent(ApplicationContextInitializedEvent event) {
        var context = event.getApplicationContext();
        var environment = context.getEnvironment();
        var contributors = SpringFactoriesLoader.forDefaultResourceLocation(context.getClassLoader())
                .load(RequiredSettingsContributor.class);

        @Nullable List<RequiredSetting> missing = null;
        for (var contributor : contributors) {
            for (var setting : contributor.requiredSettings(environment)) {
                if (!isPresent(environment, setting)) {
                    if (missing == null) {
                        missing = new ArrayList<>();
                    }
                    missing.add(setting);
                }
            }
        }
        if (missing != null) {
            throw missingSettingsFailure(missing);
        }
    }

    private static boolean isPresent(ConfigurableEnvironment environment, RequiredSetting setting) {
        String settingName = setting.settingName();
        return switch (setting.source()) {
            case CONFIGURATION_PROPERTY -> environment.containsProperty(settingName);
            case ENVIRONMENT_VARIABLE -> environment.getSystemEnvironment().containsKey(settingName);
        };
    }

    private static FailureAnalyzedException missingSettingsFailure(List<RequiredSetting> missing) {
        var order = Comparator.comparing(RequiredSetting::settingName)
                .thenComparing(RequiredSetting::source)
                .thenComparing(RequiredSetting::purpose)
                .thenComparing(RequiredSetting::howToFill);
        missing.sort(order);

        var description = new StringBuilder("Missing required settings");
        @Nullable RequiredSetting previous = null;
        for (var setting : missing) {
            if (previous == null
                    || previous.source() != setting.source()
                    || !previous.settingName().equals(setting.settingName())) {
                String sourceLabel = switch (setting.source()) {
                    case CONFIGURATION_PROPERTY -> "configuration property";
                    case ENVIRONMENT_VARIABLE -> "environment variable";
                };
                description
                        .append("\n\n")
                        .append(setting.settingName())
                        .append(" (")
                        .append(sourceLabel)
                        .append(')');
            } else if (order.compare(previous, setting) == 0) {
                continue;
            }
            description
                    .append("\n  Purpose: ")
                    .append(setting.purpose())
                    .append("\n  How to fill: ")
                    .append(setting.howToFill());
            previous = setting;
        }
        return new FailureAnalyzedException(
                description.toString(), "Supply the listed settings and restart the application.");
    }
}
