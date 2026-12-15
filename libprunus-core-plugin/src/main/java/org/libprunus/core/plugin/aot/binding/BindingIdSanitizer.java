package org.libprunus.core.plugin.aot.binding;

import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;

public final class BindingIdSanitizer {

    private static final Pattern INVALID_PACKAGE_CHARS = Pattern.compile("[^a-zA-Z0-9_$]");

    // A newer build JDK must not change generated binding names.
    private static final SourceVersion BINDING_SOURCE_VERSION = SourceVersion.RELEASE_25;

    private static final Set<String> RESERVED_GENERATED_SEGMENTS =
            Set.of("module", "requires", "transitive", "uses", "with", "to", "var", "yield", "record", "sealed");

    private BindingIdSanitizer() {
        throw new UnsupportedOperationException();
    }

    public static boolean isJavaReservedIdentifier(String segment) {
        return SourceVersion.isKeyword(segment, BINDING_SOURCE_VERSION);
    }

    public static String sanitizeForPackageSegment(String bindingId) {
        Objects.requireNonNull(bindingId, "bindingId");
        String normalized = bindingId.strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("bindingId must not be blank");
        }
        String sanitized = INVALID_PACKAGE_CHARS.matcher(normalized).replaceAll("_");
        boolean requiresHashSuffix = !sanitized.equals(normalized);
        // WHY: after INVALID_PACKAGE_CHARS scrubbing, only a leading digit can still fail
        // isJavaIdentifierStart - every other illegal start char has already become '_'.
        if (!Character.isJavaIdentifierStart(sanitized.charAt(0))) {
            sanitized = "_" + sanitized;
            requiresHashSuffix = true;
        }
        if (isJavaReservedIdentifier(sanitized) || RESERVED_GENERATED_SEGMENTS.contains(sanitized)) {
            sanitized = sanitized + "_";
            requiresHashSuffix = true;
        }
        if (requiresHashSuffix) {
            sanitized = sanitized + "_" + ShortStableHash.of(normalized);
        }
        return sanitized;
    }
}
