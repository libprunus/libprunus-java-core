package org.libprunus.core.plugin.aot.log;

import java.util.List;

record ProfileSelectors(List<String> includePackages, List<String> excludePackages, List<String> includeClassSuffixes) {
    ProfileSelectors {
        includePackages = List.copyOf(includePackages);
        excludePackages = List.copyOf(excludePackages);
        includeClassSuffixes = List.copyOf(includeClassSuffixes);
    }
}
