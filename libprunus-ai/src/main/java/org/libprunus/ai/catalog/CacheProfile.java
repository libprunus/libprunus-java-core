package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.CacheDomain;

public final class CacheProfile {

    private final CacheMechanism mechanism;
    private final Set<CacheUse> allowedUses;
    private final CacheDomain domain;
    private final Set<CacheBoundary> boundaries;
    private final Set<CacheReuseControl> reuseControls;
    private final Set<CacheClearControl> clearControls;

    private CacheProfile(Builder builder) {
        mechanism = require(builder.mechanism, "mechanism", DEFAULT);
        allowedUses = DEFAULT.copyOf(require(builder.allowedUses, "allowed uses", DEFAULT, PLURAL), "allowed uses");
        domain = require(builder.domain, "domain", DEFAULT);
        boundaries = DEFAULT.copyOf(require(builder.boundaries, "boundaries", DEFAULT, PLURAL), "boundaries");
        reuseControls =
                DEFAULT.copyOf(require(builder.reuseControls, "reuse controls", DEFAULT, PLURAL), "reuse controls");
        clearControls =
                DEFAULT.copyOf(require(builder.clearControls, "clear controls", DEFAULT, PLURAL), "clear controls");
    }

    public static Builder builder() {
        return new Builder();
    }

    public CacheMechanism mechanism() {
        return mechanism;
    }

    public Set<CacheUse> allowedUses() {
        return allowedUses;
    }

    public CacheDomain domain() {
        return domain;
    }

    public Set<CacheBoundary> boundaries() {
        return boundaries;
    }

    public Set<CacheReuseControl> reuseControls() {
        return reuseControls;
    }

    public Set<CacheClearControl> clearControls() {
        return clearControls;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof CacheProfile value
                && mechanism.equals(value.mechanism)
                && allowedUses.equals(value.allowedUses)
                && domain.equals(value.domain)
                && boundaries.equals(value.boundaries)
                && reuseControls.equals(value.reuseControls)
                && clearControls.equals(value.clearControls);
    }

    @Override
    public int hashCode() {
        int hash = mechanism.hashCode();
        hash = 31 * hash + allowedUses.hashCode();
        hash = 31 * hash + domain.hashCode();
        hash = 31 * hash + boundaries.hashCode();
        hash = 31 * hash + reuseControls.hashCode();
        return 31 * hash + clearControls.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable CacheMechanism mechanism;
        private @Nullable Set<CacheUse> allowedUses;
        private @Nullable CacheDomain domain;
        private @Nullable Set<CacheBoundary> boundaries;
        private @Nullable Set<CacheReuseControl> reuseControls;
        private @Nullable Set<CacheClearControl> clearControls;

        private Builder() {}

        public Builder mechanism(CacheMechanism value) {
            mechanism = require(value, "mechanism", DEFAULT);
            return this;
        }

        public Builder allowedUses(Set<CacheUse> value) {
            allowedUses = require(value, "allowed uses", DEFAULT, PLURAL);
            return this;
        }

        public Builder domain(CacheDomain value) {
            domain = require(value, "domain", DEFAULT);
            return this;
        }

        public Builder boundaries(Set<CacheBoundary> value) {
            boundaries = require(value, "boundaries", DEFAULT, PLURAL);
            return this;
        }

        public Builder reuseControls(Set<CacheReuseControl> value) {
            reuseControls = require(value, "reuse controls", DEFAULT, PLURAL);
            return this;
        }

        public Builder clearControls(Set<CacheClearControl> value) {
            clearControls = require(value, "clear controls", DEFAULT, PLURAL);
            return this;
        }

        public CacheProfile build() {
            lifecycle.consume(DEFAULT, "cache profile");
            return new CacheProfile(this);
        }
    }
}
