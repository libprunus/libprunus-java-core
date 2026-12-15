package org.libprunus.core.plugin.aot.log;

import java.util.List;
import org.libprunus.core.log.runtime.LogLevel;

final class MethodLoggingRule implements ProfilePredicate {

    private final String routeId;
    private final ProfileSelectors selectors;
    private final LogLevel entryLevel;
    private final LogLevel exitLevel;
    private final List<FieldExtractorRef> fieldExtractors;

    MethodLoggingRule(
            String routeId,
            ProfileSelectors selectors,
            LogLevel entryLevel,
            LogLevel exitLevel,
            List<FieldExtractorRef> fieldExtractors) {
        this.routeId = routeId;
        this.selectors = selectors;
        this.entryLevel = entryLevel;
        this.exitLevel = exitLevel;
        this.fieldExtractors = List.copyOf(fieldExtractors);
    }

    @Override
    public String routeId() {
        return routeId;
    }

    LogLevel entryLevel() {
        return entryLevel;
    }

    LogLevel exitLevel() {
        return exitLevel;
    }

    List<FieldExtractorRef> fieldExtractors() {
        return fieldExtractors;
    }

    @Override
    public ProfileSelectors selectors() {
        return selectors;
    }

    @Override
    public String ownershipConflictMessage(String binaryName) {
        return "Method owner route conflict for class " + binaryName + ": multiple MethodLoggingProfile matches";
    }
}
