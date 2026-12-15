package org.libprunus.spring.config.json;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "libprunus.json")
public record SafeJacksonProperties(@DefaultValue List<String> allowedPackages) {

    public SafeJacksonProperties {
        allowedPackages = List.copyOf(allowedPackages);
    }
}
