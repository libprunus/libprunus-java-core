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

public final class RouteCacheRestrictions {

    private final Set<CacheUse> allowedUses;
    private final Set<CacheProfile> profiles;

    public RouteCacheRestrictions(Set<CacheUse> allowedUses, Set<CacheProfile> profiles) {
        this(allowedUses, profiles, PROFILE);
    }

    public RouteCacheRestrictions(Set<CacheUse> allowedUses, Set<CacheProfile> profiles, ConstructionBounds bounds) {
        requireBounds(bounds);
        allowedUses = DEFAULT.copyOf(require(allowedUses, "allowed cache uses", DEFAULT, PLURAL), "allowed cache uses");
        requireItemCount(
                require(profiles, "route cache profiles", DEFAULT, PLURAL).size(),
                "route cache profiles",
                bounds.items(),
                ITEM_COUNT);
        profiles = DEFAULT.copyOf(profiles, "route cache profiles");
        this.allowedUses = allowedUses;
        this.profiles = profiles;
    }

    public Set<CacheUse> allowedUses() {
        return allowedUses;
    }

    public Set<CacheProfile> profiles() {
        return profiles;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof RouteCacheRestrictions value
                && allowedUses.equals(value.allowedUses)
                && profiles.equals(value.profiles);
    }

    @Override
    public int hashCode() {
        return 31 * allowedUses.hashCode() + profiles.hashCode();
    }

    @Override
    public String toString() {
        return "RouteCacheRestrictions[allowedUses=" + allowedUses + ", profiles=" + profiles + "]";
    }
}
