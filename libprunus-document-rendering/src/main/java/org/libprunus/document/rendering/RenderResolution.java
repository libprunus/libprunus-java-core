package org.libprunus.document.rendering;

import java.util.Optional;

public sealed interface RenderResolution permits RenderResolution.Resolved, RenderResolution.InvalidIntent {
    record Resolved(RenderKind kind, Optional<Renderings.Display> display) implements RenderResolution {
        public Resolved(RenderKind kind) {
            this(kind, Optional.empty());
        }
    }

    record InvalidIntent() implements RenderResolution {}
}
