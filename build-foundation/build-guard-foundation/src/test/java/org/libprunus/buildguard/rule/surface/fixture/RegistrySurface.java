package org.libprunus.buildguard.rule.surface.fixture;

import java.util.List;

public final class RegistrySurface {
    private RegistrySurface() {}

    public static String label(List<String> words) {
        return String.join(" ", words);
    }

    public static String label(Name[] names) {
        return String.join(" ", java.util.Arrays.stream(names).map(Name::value).toList());
    }

    public record Name(String value) {}
}
