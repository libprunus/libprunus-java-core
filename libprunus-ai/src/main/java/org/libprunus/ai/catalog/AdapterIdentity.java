package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public record AdapterIdentity(AdapterName name, AdapterVersion version) {

    public AdapterIdentity {
        require(name, "adapter name", DEFAULT);
        require(version, "adapter version", DEFAULT);
    }
}
