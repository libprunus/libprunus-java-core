package org.libprunus.core.plugin.aot.task;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.plugin.aot.binding.BindingIdSanitizer;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;

public final class BindingClassSelector {

    private static final Pattern FQCN_PATTERN =
            Pattern.compile("^([a-zA-Z_$][a-zA-Z\\d_$]*\\.)*[a-zA-Z_$][a-zA-Z\\d_$]*$");
    private static final List<String> RESERVED_NAMESPACE_PREFIXES =
            List.of("java.", "javax.", "jdk.", "sun.", "com.sun.");

    private BindingClassSelector() {
        throw new UnsupportedOperationException();
    }

    static SelectionResult derive(String bindingId, @Nullable String rawExplicitBindingClass) {
        return select(rawExplicitBindingClass, defaultBindingClassName(bindingId));
    }

    public static String generatedBindingClass(String bindingId, @Nullable String rawExplicitBindingClass) {
        SelectionResult selected = derive(bindingId, rawExplicitBindingClass);
        return selected.explicit() ? "" : selected.bindingClassName();
    }

    static String defaultBindingClassName(String bindingId) {
        String sanitizedId = BindingIdSanitizer.sanitizeForPackageSegment(bindingId);
        return PrunusPluginConstants.GENERATED_AOT_PACKAGE
                + "."
                + sanitizedId
                + "."
                + PrunusPluginConstants.GENERATED_AOT_BINDING_IMPL_SIMPLE_NAME;
    }

    static SelectionResult select(@Nullable String explicitBindingClass, String defaultBindingClass) {
        Objects.requireNonNull(defaultBindingClass, "defaultBindingClass");
        String normalized = BindingClassName.stripOrNull(explicitBindingClass);
        if (normalized != null) {
            if (!FQCN_PATTERN.matcher(normalized).matches()) {
                throw new IllegalArgumentException("Explicit binding class is not a valid Java FQCN: " + normalized);
            }
            if (isReservedNamespace(normalized)) {
                throw new IllegalArgumentException(
                        "Explicit binding class uses a reserved package namespace: " + normalized);
            }
            if (containsReservedKeywordSegment(normalized)) {
                throw new IllegalArgumentException(
                        "Explicit binding class contains a Java reserved keyword segment: " + normalized);
            }
            return new SelectionResult(normalized, true);
        }
        return new SelectionResult(defaultBindingClass, false);
    }

    private static boolean isReservedNamespace(String fullyQualifiedClassName) {
        String normalized = fullyQualifiedClassName.toLowerCase(Locale.ROOT);
        return RESERVED_NAMESPACE_PREFIXES.stream().anyMatch(normalized::startsWith);
    }

    private static boolean containsReservedKeywordSegment(String fullyQualifiedClassName) {
        for (String segment : fullyQualifiedClassName.split("\\.", -1)) {
            if (BindingIdSanitizer.isJavaReservedIdentifier(segment)) {
                return true;
            }
        }
        return false;
    }

    record SelectionResult(String bindingClassName, boolean explicit) {}
}
