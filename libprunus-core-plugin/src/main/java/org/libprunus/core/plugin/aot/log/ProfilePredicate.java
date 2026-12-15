package org.libprunus.core.plugin.aot.log;

import java.util.List;

sealed interface ProfilePredicate permits MethodLoggingRule, ToStringRule {

    String routeId();

    ProfileSelectors selectors();

    String ownershipConflictMessage(String binaryName);

    default boolean matches(String packageName, String className) {
        ProfileSelectors profileSelectors = selectors();
        return anyPackagePrefixMatches(profileSelectors.includePackages(), packageName)
                && !anyPackagePrefixMatches(profileSelectors.excludePackages(), packageName)
                && classNameSuffixMatches(profileSelectors.includeClassSuffixes(), className);
    }

    static boolean anyPackagePrefixMatches(List<String> prefixes, String packageName) {
        if (prefixes.isEmpty()) {
            return false;
        }
        for (String prefix : prefixes) {
            if (matchesPackage(prefix, packageName)) {
                return true;
            }
        }
        return false;
    }

    static boolean classNameSuffixMatches(List<String> suffixes, String className) {
        if (suffixes.isEmpty()) {
            return false;
        }
        for (String suffix : suffixes) {
            if (className.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPackage(String prefix, String packageName) {
        String normalized = prefix.endsWith(".") ? prefix.substring(0, prefix.length() - 1) : prefix;
        if (normalized.isEmpty()) {
            return false;
        }
        if (packageName.equals(normalized)) {
            return true;
        }
        return packageName.startsWith(normalized + ".");
    }
}
