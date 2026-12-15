package org.libprunus.core.plugin.aot.log;

final class ToStringRule implements ProfilePredicate {

    private final String routeId;
    private final ProfileSelectors selectors;

    ToStringRule(String routeId, ProfileSelectors selectors) {
        this.routeId = routeId;
        this.selectors = selectors;
    }

    @Override
    public String routeId() {
        return routeId;
    }

    @Override
    public ProfileSelectors selectors() {
        return selectors;
    }

    @Override
    public String ownershipConflictMessage(String binaryName) {
        return "ToString owner route conflict for class " + binaryName + ": multiple ToStringProfile matches";
    }
}
