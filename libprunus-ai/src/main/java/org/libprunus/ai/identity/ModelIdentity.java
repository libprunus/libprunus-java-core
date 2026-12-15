package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public record ModelIdentity(ModelKey key, ModelRevision revision, DescriptorId descriptor) {

    public ModelIdentity {
        BuilderLifecycle.require(key, "model key", DEFAULT);
        BuilderLifecycle.require(revision, "model revision", DEFAULT);
        BuilderLifecycle.require(descriptor, "model descriptor", DEFAULT);
    }
}
