package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public final class ModelDescription {

    private final ModelRegistration registration;
    private final DestinationBinding destination;
    private final AdapterIdentity adapter;
    private final Bytes semantics;
    private final Function<CapabilityScope, Optional<Resources>> resources;

    ModelDescription(ModelCatalog.Entry entry) {
        registration = entry.registration();
        destination = entry.destination();
        adapter = entry.adapter();
        semantics = entry.semantics();
        resources = entry.resources();
    }

    public ModelRegistration registration() {
        return registration;
    }

    public DestinationBinding destination() {
        return destination;
    }

    public AdapterIdentity adapter() {
        return adapter;
    }

    public Bytes semantics() {
        return semantics;
    }

    public Optional<Resources> resources(CapabilityScope scope) {
        return resources.apply(require(scope, "capability scope", DEFAULT));
    }

    public static final class Resources {
        private final List<ResourceLimit> limits;
        private final boolean physicallyRestricted;

        @NotApi
        public Resources(List<ResourceLimit> limits, boolean physicallyRestricted) {
            this.limits = List.copyOf(limits);
            this.physicallyRestricted = physicallyRestricted;
        }

        public List<ResourceLimit> limits() {
            return limits;
        }

        public boolean physicallyRestricted() {
            return physicallyRestricted;
        }
    }
}
