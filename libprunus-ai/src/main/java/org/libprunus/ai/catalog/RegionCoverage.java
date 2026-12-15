package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;

public final class RegionCoverage {

    private final Set<RegionId> allowed;
    private final Residency guarantee;

    public RegionCoverage(Set<RegionId> allowed, Residency guarantee) {
        this(allowed, guarantee, PROFILE);
    }

    public RegionCoverage(Set<RegionId> allowed, Residency guarantee, ConstructionBounds bounds) {
        requireBounds(bounds);
        requireItemCount(
                require(allowed, "allowed regions", DEFAULT, PLURAL).size(),
                "allowed regions",
                bounds.items(),
                ITEM_COUNT);
        allowed = DEFAULT.copyOf(allowed, "allowed regions");
        require(guarantee, "residency guarantee", DEFAULT);
        this.allowed = allowed;
        this.guarantee = guarantee;
    }

    public Set<RegionId> allowed() {
        return allowed;
    }

    public Residency guarantee() {
        return guarantee;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof RegionCoverage value && allowed.equals(value.allowed) && guarantee == value.guarantee;
    }

    @Override
    public int hashCode() {
        return 31 * allowed.hashCode() + guarantee.hashCode();
    }

    @Override
    public String toString() {
        return "RegionCoverage[allowed=" + allowed + ", guarantee=" + guarantee + "]";
    }
}
